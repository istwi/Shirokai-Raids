package com.shirokai.raids;

import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

/** Native save/load and admission tests; run twice in the same disposable world. */
public final class SessionInventoryIntegration implements ModInitializer {
  int ticks, checks;
  boolean done;
  final List<String> assertions = new ArrayList<>();

  void check(boolean condition, String text) {
    if (!condition) throw new AssertionError(text);
    checks++;
    assertions.add(text);
  }

  interface Operation {
    void run() throws Exception;
  }

  void fails(Operation operation, String text) throws Exception {
    boolean rejected = false;
    try {
      operation.run();
    } catch (Exception expected) {
      rejected = true;
    }
    check(rejected, text);
  }

  ListTag contents(ServerPlayer player) {
    return player.getInventory().save(new ListTag());
  }

  int count(ServerPlayer player, Item item) {
    int total = 0;
    for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
      var stack = player.getInventory().getItem(i);
      if (stack.is(item)) total += stack.getCount();
    }
    return total;
  }

  void originals(ServerPlayer player) {
    var sword = new ItemStack(Items.DIAMOND_SWORD);
    sword.set(DataComponents.CUSTOM_NAME, Component.literal("Minha espada ✦"));
    sword.setDamageValue(123);
    player.getInventory().setItem(7, sword);
    player.getInventory().setItem(3, new ItemStack(Items.DIAMOND, 17));
    player.getInventory().armor.set(0, new ItemStack(Items.DIAMOND_BOOTS));
    player.getInventory().offhand.set(0, new ItemStack(Items.SHIELD));
    player.getInventory().selected = 7;
  }

  void blockedDisk(MinecraftServer server, Operation operation) throws Exception {
    Path dir = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
    Path backup = dir.resolveSibling("playerdata-injected-backup");
    Files.move(dir, backup);
    Files.writeString(dir, "injected failure");
    try {
      operation.run();
    } finally {
      Files.delete(dir);
      Files.move(backup, dir);
    }
  }

  @Override
  public void onInitialize() {
    ServerTickEvents.END_SERVER_TICK.register(
        server -> {
          if (done || ++ticks != 30) return;
          try {
            run(server);
            finish(server, true);
          } catch (Throwable error) {
            error.printStackTrace();
            finish(server, false);
          }
        });
  }

  void run(MinecraftServer server) throws Exception {
    Path restart = Path.of("inventory-restart.json");
    if (Files.exists(restart)) {
      restart(server, restart);
      return;
    }
    var helper = new ItemRewardsIntegration();
    var p = helper.add(server, UUID.randomUUID());
    originals(p);
    ListTag expected = contents(p);
    RaidInventory.requireEmpty(p);
    check(
        contents(p).equals(expected), "Admission validation accepts and preserves occupied slots");
    RaidSessionInventory.store(p);
    check(contents(p).isEmpty(), "All regular, armor and offhand slots are cleared");
    check(
        RaidSessionInventory.active(p) && RaidInventory.locked(p),
        "Stored inventory stays protected");
    var disk =
        NbtIo.readCompressed(
            server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(p.getUUID() + ".dat"),
            NbtAccounter.unlimitedHeap());
    check(
        disk.getList("Inventory", 10).isEmpty()
            && disk.getCompound(RaidSessionInventory.KEY).getList("Items", 10).equals(expected),
        "Empty inventory and exact original snapshot saved together");
    var snapshot = RaidSessionInventory.data(p).copy();
    fails(() -> RaidSessionInventory.store(p), "Second admission cannot overwrite snapshot");
    check(RaidSessionInventory.data(p).equals(snapshot), "Rejected duplicate preserves snapshot");
    RaidSessionInventory.restore(p);
    check(
        contents(p).equals(expected) && p.getInventory().selected == 7,
        "Exact slots, components, armor, offhand and selection restored");
    var reversed = new ListTag();
    for (int i = expected.size() - 1; i >= 0; i--) reversed.add(expected.get(i).copy());
    check(RaidSessionInventory.inventoryDifference(p, reversed) == null,
        "Disk validation accepts identical items in a different NBT list order");
    var changed = reversed.copy();
    changed.getCompound(0).putInt("count", 2);
    check(RaidSessionInventory.inventoryDifference(p, changed) != null,
        "Disk validation rejects changed item contents");
    RaidSessionInventory.restore(p);
    check(contents(p).equals(expected), "Repeated restore does not duplicate original items");
    RaidSessionInventory.flush(p);
    check(RaidSessionInventory.data(p) == null, "Successful restoration clears durable snapshot");

    p.containerMenu.setCarried(new ItemStack(Items.EMERALD));
    fails(
        () -> RaidSessionInventory.store(p),
        "Cursor item rejects entry without clearing inventory");
    check(
        contents(p).equals(expected) && p.containerMenu.getCarried().is(Items.EMERALD),
        "Cursor rejection preserves cursor and inventory");
    p.containerMenu.setCarried(ItemStack.EMPTY);

    blockedDisk(
        server,
        () ->
            fails(() -> RaidSessionInventory.store(p), "Failed entry save does not admit player"));
    check(
        RaidSessionInventory.active(p) && contents(p).isEmpty(),
        "Failed save retains locked in-memory snapshot");
    RaidSessionInventory.restore(p);
    RaidSessionInventory.flush(p);
    check(contents(p).equals(expected), "Originals recovered after entry disk failure");

    RaidSessionInventory.store(p);
    p.getInventory().setItem(0, new ItemStack(Items.APPLE, 7));
    blockedDisk(
        server,
        () -> fails(() -> RaidSessionInventory.restore(p), "Failed restoration save is detected"));
    check(
        RaidSessionInventory.active(p)
            && count(p, Items.APPLE) == 7
            && count(p, Items.DIAMOND) == 0,
        "Failed restore rolls live inventory and marker back together");
    RaidSessionInventory.restore(p);
    RaidSessionInventory.flush(p);
    check(
        count(p, Items.APPLE) == 7
            && count(p, Items.DIAMOND) == 17
            && count(p, Items.DIAMOND_SWORD) == 1,
        "Retry preserves originals and extra items without duplication");
    RaidSessionInventory.flush(p);
    check(count(p, Items.APPLE) == 7, "Repeated overflow delivery does not duplicate extras");

    p.getInventory().clearContent();
    originals(p);
    RaidSessionInventory.store(p);
    var valid = RaidSessionInventory.data(p).copy();
    RaidSessionInventory.data(p).putInt("Version", 99);
    fails(() -> RaidSessionInventory.restore(p), "Unknown snapshot version fails closed");
    check(
        contents(p).isEmpty() && RaidSessionInventory.data(p) != null,
        "Invalid snapshot is not discarded");
    RaidSessionInventory.data(p, valid);
    RaidSessionInventory.restore(p);
    RaidSessionInventory.flush(p);
    check(contents(p).equals(expected), "Repaired snapshot restores exact originals");

    p.getInventory().clearContent();
    for (int slot = 0; slot < 36; slot++)
      p.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
    RaidSessionInventory.store(p);
    p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
    RaidSessionInventory.restore(p);
    RaidSessionInventory.flush(p);
    check(
        count(p, Items.STONE) == 36 * 64 && count(p, Items.DIAMOND) == 0,
        "Full original inventory is restored without replacement or drops");
    check(
        RaidSessionInventory.data(p).getList("Overflow", 10).size() == 1,
        "Extra arena item remains durably pending when full");
    p.getInventory().setItem(0, ItemStack.EMPTY);
    RaidSessionInventory.flush(p);
    check(
        count(p, Items.DIAMOND) == 3 && count(p, Items.STONE) == 35 * 64,
        "Freeing one slot delivers pending extra exactly once");
    RaidSessionInventory.flush(p);
    check(count(p, Items.DIAMOND) == 3, "Overflow replay is idempotent");

    // Exercise the player-facing menu with every main inventory slot occupied.
    var f = ShirokaiRaids.class.getDeclaredField("instance");
    f.setAccessible(true);
    var mod = (ShirokaiRaids) f.get(null);
    var config = (RaidConfig) RaidIntegrationAccess.field(mod, "config");
    config.spawnConfigured = true;
    config.x = .5;
    config.y = 200;
    config.z = .5;
    config.automaticRaids = false;
    config.entry.configured = true;
    config.entry.dimension = "minecraft:overworld";
    config.entry.x = 6.5;
    config.entry.y = 200;
    config.entry.z = .5;
    for (int center : new int[] {0, 100})
      for (int x = -12; x <= 12; x++)
        for (int z = -12; z <= 12; z++)
          server
              .overworld()
              .setBlock(
                  new BlockPos(center + x, 199, center + z), Blocks.STONE.defaultBlockState(), 3);
    RaidIntegrationAccess.invoke(mod, "begin", new Class<?>[] {String.class}, "rayquaza");
    p.getInventory().clearContent();
    originals(p);
    for (int slot = 0; slot < 36; slot++) {
      if (p.getInventory().getItem(slot).isEmpty()) {
        p.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
      }
    }
    ListTag fullInventory = contents(p);
    p.setPos(100.5, 200, 100.5);
    p.setYRot(73);
    p.setXRot(12);
    server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), "raid");
    check(p.containerMenu instanceof RaidOverviewMenu, "/raid opens the overview");
    p.containerMenu.clicked(RaidOverviewMenu.PARTICIPATION, 0,
        net.minecraft.world.inventory.ClickType.PICKUP, p);
    check(
        ShirokaiRaids.participating(p) && RaidSessionInventory.active(p) && contents(p).isEmpty(),
        "Actual command admits occupied inventory into arena with all slots empty");
    check(p.getX() == 6.5 && p.getZ() == .5, "Actual admission reaches configured arena entry");
    server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), "raid");
    check(p.containerMenu instanceof RaidOverviewMenu, "/raid opens the overview");
    p.containerMenu.clicked(RaidOverviewMenu.PARTICIPATION, 0,
        net.minecraft.world.inventory.ClickType.PICKUP, p);
    check(
        !ShirokaiRaids.participating(p) && p.getX() == 100.5 && p.getZ() == 100.5,
        "Actual exit returns to saved pre-entry location");
    check(contents(p).equals(fullInventory), "Actual exit restores all original slots and components");
    RaidSessionInventory.flush(p);
    RaidIntegrationAccess.invoke(
        mod, "finish", new Class<?>[] {boolean.class, String.class}, false, "");

    // Leave an ACTIVE snapshot on disk for the next server process.
    RaidSessionInventory.store(p);
    Files.writeString(
        restart, new com.google.gson.Gson().toJson(Map.of("uuid", p.getUUID().toString())));
    check(
        contents(p).isEmpty() && RaidSessionInventory.active(p),
        "Active snapshot prepared for real server restart");
  }

  void restart(MinecraftServer server, Path file) throws Exception {
    UUID id =
        UUID.fromString(
            com.google.gson.JsonParser.parseString(Files.readString(file))
                .getAsJsonObject()
                .get("uuid")
                .getAsString());
    var disk =
        NbtIo.readCompressed(
            server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"),
            NbtAccounter.unlimitedHeap());
    var expected = disk.getCompound(RaidSessionInventory.KEY).getList("Items", 10).copy();
    var p = new ItemRewardsIntegration().add(server, id);
    p.load(disk);
    check(
        RaidSessionInventory.active(p) && contents(p).isEmpty(),
        "New server process loads active snapshot and empty inventory");
    RaidSessionInventory.restore(p);
    check(contents(p).equals(expected), "Restart restores original slots and item components");
    var restored =
        NbtIo.readCompressed(
            server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"),
            NbtAccounter.unlimitedHeap());
    p.load(restored);
    RaidSessionInventory.restore(p);
    RaidSessionInventory.flush(p);
    check(
        contents(p).equals(expected) && RaidSessionInventory.data(p) == null,
        "Reload after restoration marker does not restore originals twice");
    var previous = new ItemRewardsIntegration().add(server, UUID.randomUUID());
    originals(previous);
    RaidSessionInventory.store(previous);
    var respawn = new ItemRewardsIntegration().add(server, UUID.randomUUID());
    respawn.restoreFrom(previous, false);
    check(RaidSessionInventory.active(respawn), "Vanilla respawn clone copies the active snapshot");
    RaidSessionInventory.restore(respawn);
    RaidSessionInventory.flush(respawn);
    check(
        count(respawn, Items.DIAMOND_SWORD) == 1 && count(respawn, Items.DIAMOND) == 17,
        "Respawn restores originals without vanilla death drops duplicating them");
  }

  void finish(MinecraftServer server, boolean passed) {
    done = true;
    try {
      Files.writeString(
          Path.of("session-inventory-results.json"),
          new com.google.gson.GsonBuilder()
              .setPrettyPrinting()
              .create()
              .toJson(
                  Map.of(
                      "passed",
                      passed,
                      "checks",
                      checks,
                      "assertions",
                      assertions,
                      "realClients",
                      0)));
    } catch (Exception error) {
      error.printStackTrace();
    }
    server.halt(false);
  }
}
