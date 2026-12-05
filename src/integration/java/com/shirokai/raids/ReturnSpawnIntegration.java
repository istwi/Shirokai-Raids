package com.shirokai.raids;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public final class ReturnSpawnIntegration implements ModInitializer {
  int ticks, checks;
  boolean done;
  Object mod;
  RaidState state;
  Probe player;
  Path config;
  boolean essentials;

  static final class Probe extends ServerPlayer {
    final List<String> messages = new ArrayList<>();
    final List<Vec3> destinations = new ArrayList<>();
    Vec3 rejectedDestination;
    boolean mismatchSavedPosition;

    Probe(MinecraftServer s) {
      super(
          s,
          s.overworld(),
          new GameProfile(UUID.randomUUID(), "ReturnProbe"),
          ClientInformation.createDefault());
    }

    @Override
    public void sendSystemMessage(net.minecraft.network.chat.Component c) {
      messages.add(c.getString());
      super.sendSystemMessage(c);
    }

    @Override
    public boolean teleportTo(
        ServerLevel world, double x, double y, double z, Set<RelativeMovement> flags,
        float yaw, float pitch) {
      Vec3 point = new Vec3(x, y, z);
      destinations.add(point);
      return !point.equals(rejectedDestination) && super.teleportTo(world, x, y, z, flags, yaw, pitch);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
      super.addAdditionalSaveData(tag);
      if (mismatchSavedPosition) {
        ListTag position = new ListTag();
        position.add(DoubleTag.valueOf(getX() + 1));
        position.add(DoubleTag.valueOf(getY()));
        position.add(DoubleTag.valueOf(getZ()));
        tag.put("Pos", position);
      }
    }
  }

  void require(boolean c, String m) {
    if (!c) throw new AssertionError(m);
    checks++;
  }

  @Override
  public void onInitialize() {
    ServerTickEvents.END_SERVER_TICK.register(
        s -> {
          if (done || ++ticks != 30) return;
          try {
            run(s);
            finish(s, true, "Native return/spawn recovery passed");
          } catch (Throwable e) {
            e.printStackTrace();
            finish(s, false, e.toString());
          }
        });
  }

  void resetRetry() throws Exception {
    var map = (Map<?, ?>) RaidIntegrationAccess.field(mod, "returnAttempts");
    var attempt = map.get(player.getUUID());
    if (attempt != null) RaidIntegrationAccess.field(attempt, "next", 0L);
  }

  void origin(String dim, double x, double y, double z) throws Exception {
    var p = new RaidState.ReturnPosition(dim, x, y, z, 0, 0);
    p.raid = UUID.randomUUID().toString();
    state.returns.put(player.getUUID().toString(), p);
    resetRetry();
    player.setPos(.5, 200, .5);
  }

  void leave(MinecraftServer s) throws Exception {
    s.getCommands()
        .performPrefixedCommand(player.createCommandSourceStack().withPermission(4), "raid");
    if (!(player.containerMenu instanceof RaidOverviewMenu menu)) {
      throw new AssertionError("The /raid menu did not open");
    }
    menu.clicked(RaidOverviewMenu.PARTICIPATION, 0, ClickType.PICKUP, player);
  }

  void returned(double x, double y, double z) throws Exception {
    require(
        player.position().distanceToSqr(new Vec3(x, y, z)) < 1e-8,
        "Expected confirmed destination, actual=" + player.position());
    require(
        !state.returns.containsKey(player.getUUID().toString()),
        "Return reservation removed only after success");
    require(!ShirokaiRaids.participating(player), "Participation cleared");
    require(
        !ShirokaiRaids.blockCommand(player.createCommandSourceStack(), "spawn"),
        "Commands unlocked after confirmed return");
    require(
        player.getInventory().getItem(0).is(Items.DIAMOND)
            && player.getInventory().getItem(0).getCount() == 7,
        "Inventory preserved");
  }

  void floor(MinecraftServer s, int x, int z) {
    s.overworld().getChunkAt(new BlockPos(x, 200, z));
    for (int dx = -5; dx <= 5; dx++)
      for (int dz = -5; dz <= 5; dz++)
        s.overworld()
            .setBlock(new BlockPos(x + dx, 199, z + dz), Blocks.STONE.defaultBlockState(), 3);
  }

  void verifyRefusedAlternative(MinecraftServer s) throws Exception {
    origin("missing:world", 10, 200, 10);
    player.rejectedDestination = new Vec3(1000.5, 200, 1000.5);
    player.destinations.clear();
    leave(s);
    Vec3 alternate = player.position();
    require(
        player.destinations.size() >= 2
            && alternate.distanceToSqr(player.rejectedDestination) > 0
            && alternate.distanceToSqr(player.rejectedDestination) < 33,
        "Return continued after the first alternative was refused");
    returned(alternate.x, alternate.y, alternate.z);
    player.rejectedDestination = null;
  }

  void run(MinecraftServer s) throws Exception {
    essentials = FabricLoader.getInstance().isModLoaded("shirokai_essentials");
    config =
        FabricLoader.getInstance().getConfigDir().resolve("shirokai-raids/recovery-spawn.json");
    Files.deleteIfExists(config);
    var f = ShirokaiRaids.class.getDeclaredField("instance");
    f.setAccessible(true);
    mod = f.get(null);
    state = (RaidState) RaidIntegrationAccess.field(mod, "state");
    player = new Probe(s);
    player.connection =
        FakePlayer.get(s.overworld(), new GameProfile(UUID.randomUUID(), "ConnectionProbe"))
            .connection;
    player.connection.player = player;
    for (var field : PlayerList.class.getDeclaredFields())
      if (field.getGenericType() instanceof ParameterizedType type
          && type.getRawType() == Map.class
          && Arrays.equals(
              type.getActualTypeArguments(), new Type[] {UUID.class, ServerPlayer.class})) {
        field.setAccessible(true);
        ((Map<UUID, ServerPlayer>) field.get(s.getPlayerList())).put(player.getUUID(), player);
        break;
      }
    s.getPlayerList().getPlayers().add(player);
    floor(s, 0, 0);
    floor(s, 100, 100);
    floor(s, 1000, 1000);
    player.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
    s.overworld()
        .setDefaultSpawnPos(
            essentials ? new BlockPos(2000, 200, 2000) : new BlockPos(1000, 200, 1000), 0);
    if (essentials) {
      player.setPos(1000.5, 200, 1000.5);
      s.getCommands()
          .performPrefixedCommand(player.createCommandSourceStack().withPermission(4), "setspawn");
    }
    if (Boolean.getBoolean("shirokai.integration.returnRepro")) {
      verifyRefusedAlternative(s);
      return;
    }
    var target = RaidReturnFallback.spawns(player).getFirst();
    require(
        target.dimension.equals("minecraft:overworld")
            && target.x == 1000.5
            && target.y == 200
            && target.z == 1000.5,
        "Actual Essentials /spawn or vanilla spawn resolved");
    origin("minecraft:overworld", 100.5, 200, 100.5);
    leave(s);
    returned(100.5, 200, 100.5);
    require(
        player.messages.stream().noneMatch(m -> m.contains("local anterior estava indisponível")),
        "Valid origin still preferred");
    for (var invalid :
        List.of(
            new RaidState.ReturnPosition("missing:world", 100, 200, 100, 0, 0),
            new RaidState.ReturnPosition("minecraft:overworld", 100.5, 250, 100.5, 0, 0),
            new RaidState.ReturnPosition("minecraft:overworld", 40000000, 200, 100.5, 0, 0))) {
      origin(invalid.dimension, invalid.x, invalid.y, invalid.z);
      require(
          ShirokaiRaids.blockCommand(player.createCommandSourceStack(), "spawn"),
          "Commands protected while pending");
      leave(s);
      returned(1000.5, 200, 1000.5);
    }
    s.overworld().setBlock(new BlockPos(100, 200, 100), Blocks.STONE.defaultBlockState(), 3);
    origin("minecraft:overworld", 100.5, 200, 100.5);
    leave(s);
    require(player.position().distanceToSqr(new Vec3(100.5, 200, 100.5)) <= 2,
        "Obstructed origin returns to nearby safe ground");
    returned(player.getX(), player.getY(), player.getZ());
    s.overworld().setBlock(new BlockPos(100, 200, 100), Blocks.AIR.defaultBlockState(), 3);
    require(
        player.messages.stream().anyMatch(m -> m.contains("local anterior estava indisponível")),
        "Fallback explained in chat");
    JsonFiles.write(
        config, new RaidState.ReturnPosition("minecraft:overworld", 100.5, 202, 100.5, 0, 0));
    origin("missing:world", 10, 200, 10);
    leave(s);
    returned(100.5, 200, 100.5);
    JsonFiles.write(
        config, new RaidState.ReturnPosition("minecraft:overworld", 500.5, 250, 500.5, 0, 0));
    origin("missing:world", 10, 200, 10);
    leave(s);
    returned(1000.5, 200, 1000.5);

    var vanillaSpawn = s.overworld().getSharedSpawnPos();
    s.overworld().setDefaultSpawnPos(new BlockPos(2500, 250, 2500), 0);
    if (essentials) {
      player.setPos(2500.5, 250, 2500.5);
      s.getCommands()
          .performPrefixedCommand(player.createCommandSourceStack().withPermission(4), "setspawn");
    }
    origin("missing:world", 10, 200, 10);
    var saved = state.returns.get(player.getUUID().toString());
    leave(s);
    require(
        state.returns.get(player.getUUID().toString()) == saved,
        "Unsafe alternate preserves original reservation");
    require(
        ShirokaiRaids.blockCommand(player.createCommandSourceStack(), "spawn"),
        "Failed return does not unlock commands");
    require(
        player.messages.stream()
            .anyMatch(m -> m.contains("Retorno pendente: dimensão de origem indisponível")),
        "Manual exit shows actual pending reason");
    s.overworld().setDefaultSpawnPos(vanillaSpawn, 0);
    if (essentials) {
      player.setPos(1000.5, 200, 1000.5);
      s.getCommands()
          .performPrefixedCommand(player.createCommandSourceStack().withPermission(4), "setspawn");
    }
    Files.deleteIfExists(config);
    resetRetry();
    // A real filesystem failure must not erase the pending origin or unlock commands.
    RaidIntegrationAccess.invoke(mod, "save", new Class<?>[0]);
    Path statePath = (Path) RaidIntegrationAccess.field(mod, "statePath"),
        backup = statePath.resolveSibling("state-test-backup.json");
    Files.move(statePath, backup, StandardCopyOption.REPLACE_EXISTING);
    Files.createDirectory(statePath);
    Files.writeString(statePath.resolve("block"), "fixture");
    try {
      leave(s);
      require(
          state.returns.get(player.getUUID().toString()) == saved,
          "IO failure preserves original pending object");
      require(
          ShirokaiRaids.blockCommand(player.createCommandSourceStack(), "spawn"),
          "IO failure keeps commands protected");
      require(
          JsonFiles.read(backup, RaidState.class)
              .returns
              .get(player.getUUID().toString())
              .dimension
              .equals("missing:world"),
          "Saved original preserved during write failure");
    } finally {
      Files.deleteIfExists(statePath.resolve("block"));
      Files.delete(statePath);
      Files.move(backup, statePath, StandardCopyOption.REPLACE_EXISTING);
      RaidIntegrationAccess.field(mod, "healthy", true);
    }
    resetRetry();
    leave(s);
    returned(1000.5, 200, 1000.5);
    var path =
        s.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("playerdata/" + player.getUUID() + ".dat");
    var nbt = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
    require(
        nbt.getList("Pos", 6).getDouble(0) == 1000.5
            && nbt.getString("Dimension").equals("minecraft:overworld"),
        "Confirmed destination persisted in playerdata");

    // The first physically safe position can still be refused by a teleport hook.
    verifyRefusedAlternative(s);

    // A mismatch in the persisted position must be retried without teleporting twice.
    origin("minecraft:overworld", 100.5, 200, 100.5);
    player.destinations.clear();
    player.mismatchSavedPosition = true;
    leave(s);
    require(state.returns.containsKey(player.getUUID().toString()), "Unconfirmed disk write keeps return");
    require(player.position().equals(new Vec3(100.5, 200, 100.5)), "Teleport succeeded before save failed");
    player.mismatchSavedPosition = false;
    resetRetry();
    leave(s);
    returned(100.5, 200, 100.5);
    require(player.destinations.size() == 1, "Retry saved the confirmed destination without another teleport");

    // Older releases could leave both the legacy backup and the restored inventory in playerdata.
    origin("minecraft:overworld", 100.5, 200, 100.5);
    RaidInventoryAccess inventoryAccess = (RaidInventoryAccess) (Object) player;
    CompoundTag legacy = new CompoundTag();
    legacy.putInt("Version", 1);
    legacy.putInt("Selected", player.getInventory().selected);
    legacy.put("Items", player.getInventory().save(new ListTag()));
    inventoryAccess.shirokaiInventory(legacy);
    leave(s);
    returned(100.5, 200, 100.5);
    require(!RaidLegacyInventory.pending(player), "Existing restored items settle legacy backup");
    require(
        !NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()).contains(RaidLegacyInventory.KEY),
        "Settled legacy backup removed on disk");

    origin("minecraft:overworld", 100.5, 200, 100.5);
    inventoryAccess.shirokaiInventory(legacy.copy());
    player.getInventory().setItem(1, new ItemStack(Items.EMERALD));
    leave(s);
    require(RaidLegacyInventory.pending(player)
            && player.getInventory().getItem(1).is(Items.EMERALD)
            && state.returns.containsKey(player.getUUID().toString()),
        "Different live items and the legacy backup are both retained");
    player.getInventory().setItem(1, ItemStack.EMPTY);
    resetRetry();
    leave(s);
    returned(100.5, 200, 100.5);

    s.overworld().setBlock(new BlockPos(100, 199, 100), Blocks.AIR.defaultBlockState(), 3);
    s.overworld().setBlock(new BlockPos(100, 200, 100),
        Blocks.STONE_SLAB.defaultBlockState(), 3);
    origin("minecraft:overworld", 100.5, 200.5, 100.5);
    leave(s);
    returned(100.5, 200.5, 100.5);

    var raidConfig = (RaidConfig) RaidIntegrationAccess.field(mod, "config");
    raidConfig.spawnConfigured = true;
    raidConfig.x = .5;
    raidConfig.y = 200;
    raidConfig.z = .5;
    raidConfig.arenaRadius = 24;
    origin("missing:world", 10, 200, 10);
    player.setPos(100.5, 200.5, 100.5);
    RaidSessionInventory.store(player);
    player.destinations.clear();
    leave(s);
    returned(100.5, 200.5, 100.5);
    require(player.destinations.isEmpty(), "A player already outside finished in place");
    require(RaidSessionInventory.data(player) == null, "Recovered player can join another raid");

    origin("missing:world", 10, 200, 10);
    player.destinations.clear();
    RaidSessionInventory.store(player);
    leave(s);
    returned(1000.5, 200, 1000.5);
    require(player.destinations.size() == 1, "A player still in the arena was taken to the spawn");
  }

  void finish(MinecraftServer s, boolean passed, String message) {
    done = true;
    try {
      Files.writeString(
          Path.of("returnspawn-results.json"),
          new com.google.gson.GsonBuilder()
              .setPrettyPrinting()
              .create()
              .toJson(
                  Map.of(
                      "passed",
                      passed,
                      "checks",
                      checks,
                      "message",
                      message,
                      "realClients",
                      0,
                      "essentials",
                      essentials,
                      "guard",
                      FabricLoader.getInstance().isModLoaded("shirokai_guard"))));
    } catch (Exception e) {
      e.printStackTrace();
    }
    System.out.println("RETURN_SPAWN " + passed + " " + checks + " " + message);
    s.halt(false);
  }
}
