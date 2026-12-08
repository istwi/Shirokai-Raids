package com.shirokai.raids;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.api.battles.model.PokemonBattle;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.shirokai.raids.core.RaidDamageTracker;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Real Fabric/Cobblemon lifecycle with simulated players; no external quiz dependency. */
public final class ExitRewardsIntegration implements ModInitializer {
  int ticks, scenario, started, checks;
  boolean done, triggered, returned, freed;
  ShirokaiRaids mod;
  RaidState state;
  RaidCapture captures;
  RaidRewardJournal journal;
  ServerPlayer player;
  RaidRewardJournal.Grant reward;
  Object session;
  String raid;
  final List<String> assertions = new ArrayList<>();
  final String[] names = {
    "captured",
    "capture-timeout",
    "capture-defeat",
    "no-balls",
    "manual-exit",
    "boss-defeat",
    "raid-timeout",
    "inventory-full"
  };

  void check(boolean condition, String text) {
    if (!condition) throw new AssertionError(names[scenario] + ": " + text);
    checks++;
    assertions.add(names[scenario] + ": " + text);
  }

  Object get(Object owner, String name) throws Exception {
    return RaidIntegrationAccess.field(owner, name);
  }

  Object call(Object owner, String name, Class<?>[] types, Object... args) throws Exception {
    var method = owner.getClass().getDeclaredMethod(name, types);
    method.setAccessible(true);
    return method.invoke(owner, args);
  }

  public void onInitialize() {
    ServerTickEvents.END_SERVER_TICK.register(
        server -> {
          if (done || ++ticks < 30) return;
          try {
            if (mod == null) setup(server);
            if (player == null) start(server);
            step(server);
            if (ticks - started > 400)
              throw new AssertionError("Exit/reward timeout: " + names[scenario]);
          } catch (Throwable error) {
            error.printStackTrace();
            finish(server, false, error.toString());
          }
        });
  }

  void setup(MinecraftServer server) throws Exception {
    var field = ShirokaiRaids.class.getDeclaredField("instance");
    field.setAccessible(true);
    scenario = Integer.getInteger("shirokai.exit.scenario", 0);
    mod = (ShirokaiRaids) field.get(null);
    state = (RaidState) get(mod, "state");
    captures = (RaidCapture) get(mod, "captures");
    journal = (RaidRewardJournal) get(mod, "modularRewards");
    for (int center : new int[] {0, 100}) {
      server.overworld().getChunkAt(new BlockPos(center, 200, center));
      for (int x = -8; x <= 8; x++)
        for (int z = -8; z <= 8; z++)
          server
              .overworld()
              .setBlock(
                  new BlockPos(center + x, 199, center + z), Blocks.STONE.defaultBlockState(), 3);
    }
    var config = (RaidConfig) get(mod, "config");
    config.spawnConfigured = true;
    config.x = .5;
    config.y = 200;
    config.z = .5;
    config.automaticRaids = false;
  }

  void start(MinecraftServer server) throws Exception {
    started = ticks;
    triggered = false;
    returned = false;
    freed = false;
    session = null;
    player = new ItemRewardsIntegration().add(server, UUID.randomUUID());
    player.setPos(.5, 200, .5);
    var pokemon = PokemonProperties.Companion.parse("mewtwo level=100 moves=falseswipe").create();
    Cobblemon.INSTANCE.getStorage().getParty(player).add(pokemon);
    raid = UUID.randomUUID().toString();
    if (scenario == 5 || scenario == 6) {
      call(mod, "begin", new Class<?>[] {String.class}, "rayquaza");
      raid = (String) get(get(mod, "active"), "id");
    }
    var origin = new RaidState.ReturnPosition("minecraft:overworld", 100.5, 200, 100.5, 73, 12);
    origin.raid = raid;
    state.returns.put(player.getUUID().toString(), origin);
    if (Boolean.getBoolean("shirokai.exit.inventory")) {
      player.getInventory().setItem(5, new ItemStack(Items.DIAMOND_SWORD));
      player.getInventory().armor.set(0, new ItemStack(Items.DIAMOND_BOOTS));
      player.getInventory().offhand.set(0, new ItemStack(Items.SHIELD));
      player.getInventory().selected = 5;
      if (scenario == 7)
        for (int i = 0; i < 36; i++)
          player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
      call(mod, "save", new Class<?>[] {});
      RaidSessionInventory.store(player);
      check(
          player.getInventory().save(new net.minecraft.nbt.ListTag()).isEmpty(),
          "original inventory durably stored and cleared");
    }
    var settings = RaidRewardSettings.defaults();
    var prize = new RaidRewardSettings.Reward("exit-proof", "item", "minecraft:diamond", 4, 4);
    prize.baseMultiplier = 1;
    prize.damageMultiplier = 0;
    settings.general.pools.put("normal", List.of(prize));
    settings.top3.chances.put("normal", List.of(0d, 0d, 0d));
    if (scenario == 5) {
      reward = null;
      settings.integrations.legacyItems = true;
      var active = get(mod, "active");
      RaidIntegrationAccess.field(active, "rewardSettings", settings);
      var table = RaidConfig.Rewards.defaults();
      var tier = new RaidConfig.RewardTier("proof", 0, 100, 0, 0, 0);
      tier.rarityChances = Map.of("common", 100);
      table.tiers = List.of(tier);
      table.itemPools =
          Map.of("common", List.of(new RaidConfig.Reward("minecraft:emerald", 6, 6, 100)));
      RaidIntegrationAccess.field(active, "legacyRewards", table);
      var health = (com.shirokai.raids.core.RaidCombatCoordinator) get(active, "health");
      ((RaidDamageTracker) get(active, "damage"))
          .record(
              player.getUUID(),
              "ExitProbe",
              pokemon.getUuid(),
              health.maximum(),
              System.currentTimeMillis());
    } else {
      journal.award(
          raid,
          "rayquaza",
          "normal",
          1000,
          List.of(new RaidDamageTracker.Entry(player.getUUID(), "ExitProbe", 1000, 1, 1, Set.of())),
          settings,
          new Random(1));
      reward =
          state.modularRewards.grants.values().stream()
              .filter(g -> g.player.equals(player.getUUID().toString()))
              .findFirst()
              .orElseThrow();
      state
          .pending
          .computeIfAbsent(player.getUUID().toString(), k -> new ArrayList<>())
          .add(new RaidState.Pending(raid, "minecraft:emerald", 3));
    }
    if (scenario < 4) {
      var config = (RaidConfig) get(mod, "config");
      captures.award(
          raid,
          new RaidConfig.Boss(),
          config,
          List.of(new RaidDamageTracker.Entry(player.getUUID(), "ExitProbe", 1000, 1, 1, Set.of())),
          Set.of(player.getUUID()),
          System.currentTimeMillis());
      captures.start(player);
      session = ((Map<?, ?>) get(captures, "sessions")).get(player.getUUID());
      check(session != null, "real capture session started");
      if (scenario == 2)
        call(
            captures,
            "beginBattle",
            new Class<?>[] {session.getClass(), UUID.class},
            session,
            pokemon.getUuid());
    }
    if (scenario == 5)
      ((TraditionalRaidBattles) get(get(mod, "active"), "battles"))
          .challenge(player, pokemon.getUuid());
    if (scenario == 7 && !Boolean.getBoolean("shirokai.exit.inventory"))
      for (int i = 0; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
    call(mod, "save", new Class<?>[] {});
    journal.tick(4);
    check(
        count(Items.DIAMOND) == 0 && count(Items.EMERALD) == 0, "rewards held while participating");
  }

  int count(Item item) {
    return player.getInventory().items.stream()
        .filter(s -> s.is(item))
        .mapToInt(ItemStack::getCount)
        .sum();
  }

  void step(MinecraftServer server) throws Exception {
    if (!triggered && ticks - started >= 20) {
      switch (scenario) {
        case 0 -> {
          // Exercise the delayed success branch used by the real capture callback.
          RaidIntegrationAccess.field(session, "result", RaidCapture.Outcome.CAPTURED);
          RaidIntegrationAccess.field(session, "finishAt", 0L);
          captures.tick(System.currentTimeMillis());
        }
        case 1 -> captures.tick(Long.MAX_VALUE);
        case 2 -> {
          var battle = (PokemonBattle) get(session, "battle");
          check(battle != null, "native capture battle created");
          var grant = (RaidState.CaptureGrant) get(session, "grant");
          long deadline = grant.expiresAt;
          int balls = grant.remaining;
          Cobblemon.INSTANCE.getStorage().getParty(player).get(0).setCurrentHealth(0);
          battle.stop();
          captures.tick(System.currentTimeMillis());
          check(captures.active(player.getUUID()), "defeated player can heal in capture arena");
          check(grant.expiresAt == deadline && grant.remaining == balls,
              "defeat preserves capture deadline and ball budget");
        }
        case 3 -> captures.close(player, RaidCapture.Outcome.NO_BALLS);
        case 4, 7 -> {
          server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), "raid");
          check(player.containerMenu instanceof RaidOverviewMenu, "/raid opens the overview");
          player.containerMenu.clicked(RaidOverviewMenu.PARTICIPATION, 0,
              net.minecraft.world.inventory.ClickType.PICKUP, player);
        }
        case 5 -> {
          var battle =
              com.cobblemon.mod.common.battles.BattleRegistry.getBattleByParticipatingPlayer(
                  player);
          check(battle != null, "native boss battle created");
          Cobblemon.INSTANCE.getStorage().getParty(player).get(0).setCurrentHealth(0);
          battle.stop();
          ((TraditionalRaidBattles) get(get(mod, "active"), "battles")).tick();
        }
        case 6 -> {
          RaidIntegrationAccess.field(get(mod, "active"), "ends", 0L);
        }
      }
      triggered = true;
    }
    if (triggered && (scenario == 2 || scenario == 5) && !freed) {
      if (ticks - started < 60) return;
      check(ShirokaiRaids.participating(player), "team defeat retains arena participation");
      check(!ShirokaiRaids.returnPending(player.getUUID()), "team defeat does not schedule home return");
      check(player.position().distanceToSqr(new Vec3(100.5, 200, 100.5)) > 1,
          "defeated player remains away from original home position");
      Cobblemon.INSTANCE.getStorage().getParty(player).get(0).heal();
      check(Cobblemon.INSTANCE.getStorage().getParty(player).get(0).getCurrentHealth() > 0,
          "party can heal before leaving the arena");
      server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), "raid sair");
      freed = true;
    }
    if (!triggered || ShirokaiRaids.participating(player)) return;
    if (!returned) {
      check(
          player.position().distanceToSqr(new Vec3(100.5, 200, 100.5)) < 1e-8,
          "returned to original coordinates");
      check(player.getYRot() == 73 && player.getXRot() == 12, "original orientation preserved");
      if (Boolean.getBoolean("shirokai.exit.inventory")) {
        check(
            player.getInventory().armor.get(0).is(Items.DIAMOND_BOOTS)
                && player.getOffhandItem().is(Items.SHIELD),
            "original armor and offhand restored");
        if (scenario != 7)
          check(
              player.getInventory().getItem(5).is(Items.DIAMOND_SWORD)
                  && player.getInventory().selected == 5,
              "original item slot and selection restored");
        else
          check(count(Items.STONE) == 36 * 64, "full original inventory restored before rewards");
      }
      returned = true;
    }
    if (scenario == 5 && reward == null) {
      var damage = (RaidDamageTracker) get(get(mod, "active"), "damage");
      check(damage.damage(player.getUUID()) > 0, "contribution retained after individual defeat");
      call(mod, "finish", new Class<?>[] {boolean.class, String.class}, true, "");
      reward =
          state.modularRewards.grants.values().stream()
              .filter(g -> g.raid.equals(raid) && g.player.equals(player.getUUID().toString()))
              .findFirst()
              .orElseThrow();
      check(
          state.completed.contains(raid),
          "normal victory pipeline awards the departed participant");
    }
    if (scenario == 7 && !freed) {
      if (ticks - started < 100) return;
      check(
          count(Items.DIAMOND) == 0 && count(Items.EMERALD) == 0,
          "full inventory retains pending rewards");
      player.getInventory().setItem(0, ItemStack.EMPTY);
      player.getInventory().setItem(1, ItemStack.EMPTY);
      freed = true;
      return;
    }
    if (reward.status != RaidRewardJournal.Status.DONE || count(Items.EMERALD) != 3) return;
    if (ticks - started < 180) return;
    check(count(Items.DIAMOND) == 2, "modular reward inserted exactly once");
    check(count(Items.EMERALD) == 3, "legacy reward inserted exactly once");
    check(
        !captures.active(player.getUUID()) && !captures.hasGrant(player),
        "capture and grant cleaned up");
    check(
        player.getInventory().items.stream().noneMatch(RaidCapture::isBall),
        "temporary raid balls removed");
    check(
        count(Items.DIAMOND) == 2 && count(Items.EMERALD) == 3, "retries do not duplicate rewards");
    if (scenario == 5) call(mod, "finish", new Class<?>[] {boolean.class, String.class}, false, "");
    player = null;
    if (System.getProperty("shirokai.exit.scenario") != null || ++scenario == names.length)
      finish(server, true, "All selected exit/reward scenarios passed");
  }

  void finish(MinecraftServer server, boolean passed, String message) {
    done = true;
    try {
      Files.writeString(
          Path.of("exit-rewards-results.json"),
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
