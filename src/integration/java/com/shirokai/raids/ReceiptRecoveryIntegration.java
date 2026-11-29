package com.shirokai.raids;

import com.shirokai.raids.core.RaidDamageTracker;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.level.storage.LevelResource;

/** Native receipt protocol test; no Crates token minting or economy payment is invoked. */
public final class ReceiptRecoveryIntegration implements ModInitializer {
  int ticks, phase, checks;
  boolean done;
  RaidState state;
  RaidRewardJournal journal;
  ServerPlayer player;
  RaidRewardJournal.Grant first, missing, memory, recovered, broken, money, manual;
  Path playerFile;
  byte[] goodFile;
  final List<String> logs = new ArrayList<>();

  void check(String name, boolean result) {
    checks++;
    if (!result) throw new AssertionError(name);
  }

  RaidRewardJournal.Grant reserve(String type, String reference, int count) {
    var settings = RaidRewardSettings.defaults();
    // Release 0.1.35 halves physical rewards before reservation.
    int configured = type.equals("item") || type.equals("fragment") ? count * 2 : count;
    var reward = new RaidRewardSettings.Reward("proof", type, reference, configured, configured);
    reward.baseMultiplier = 1;
    reward.damageMultiplier = 0;
    settings.general.pools.put("normal", List.of(reward));
    settings.top3.chances.put("normal", List.of(0d, 0d, 0d));
    String raid = UUID.randomUUID().toString();
    journal.award(
        raid,
        "rayquaza",
        "normal",
        1000,
        List.of(new RaidDamageTracker.Entry(player.getUUID(), "ProofOwner", 1000, 1, 1, Set.of())),
        settings,
        new Random(1));
    return state.modularRewards.grants.values().stream()
        .filter(g -> g.raid.equals(raid))
        .findFirst()
        .orElseThrow();
  }

  int count(Item item) {
    int n = 0;
    for (var stack : player.getInventory().items) if (stack.is(item)) n += stack.getCount();
    return n;
  }

  boolean saved(String transaction) throws Exception {
    var n = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
    var tags = n.getList("Tags", Tag.TAG_STRING);
    for (int i = 0; i < tags.size(); i++)
      if (tags.getString(i).equals("shirokai_modular:" + transaction)) return true;
    return false;
  }

  PlayerRewardTarget target() {
    return new PlayerRewardTarget(player.server, player, "shirokai_modular:");
  }

  void apply(RaidRewardJournal.Grant grant, Item item, int amount, boolean save) throws Exception {
    var transfer = target().plan(new ItemStack(item), amount);
    if (transfer == null || transfer.count() != amount)
      throw new AssertionError("fixture capacity");
    transfer.apply(grant.id);
    if (save) target().saveAndVerify(grant.id);
  }

  public void onInitialize() {
    ServerTickEvents.END_SERVER_TICK.register(
        s -> {
          if (done || ++ticks < 30) return;
          try {
            run(s);
            if (ticks > 600) throw new AssertionError("Receipt fixture timed out");
          } catch (Throwable e) {
            e.printStackTrace();
            finish(s, false, e.toString());
          }
        });
  }

  void run(MinecraftServer s) throws Exception {
    if (phase == 0) {
      var f = ShirokaiRaids.class.getDeclaredField("instance");
      f.setAccessible(true);
      var mod = f.get(null);
      var sf = ShirokaiRaids.class.getDeclaredField("state");
      sf.setAccessible(true);
      state = (RaidState) sf.get(mod);
      var jf = ShirokaiRaids.class.getDeclaredField("modularRewards");
      jf.setAccessible(true);
      var old = (RaidRewardJournal) jf.get(mod);
      var save = ShirokaiRaids.class.getDeclaredMethod("save");
      save.setAccessible(true);
      journal =
          new RaidRewardJournal(
              state.modularRewards,
              () -> {
                try {
                  save.invoke(mod);
                } catch (Exception error) {
                  throw new IllegalStateException(error);
                }
              },
              s,
              logs::add);
      for (var e : old.handlers().entrySet()) journal.register(e.getKey(), e.getValue());
      jf.set(mod, journal);
      RaidRewardDispatch.configure(journal, s);
      player = new ItemRewardsIntegration().add(s, UUID.randomUUID());
      playerFile = s.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getUUID() + ".dat");
      first = reserve("fragment", "caixa_inicial_rara", 1);
      apply(first, Items.PRISMARINE_SHARD, 1, true);
      first.status = RaidRewardJournal.Status.UNCERTAIN;
      save.invoke(mod);
      check("Existing fragment receipt is in actual saved player NBT", saved(first.id));
      PendingRewardMenu.open(
          player, state, java.time.ZoneId.of("America/Sao_Paulo"), 0, () -> true, () -> {});
      check(
          "Uncertain receipt is initially visible before reconciliation",
          ((ChestMenu) player.containerMenu).getContainer().getItem(0).is(Items.PRISMARINE_SHARD));
      RaidRewardDispatch.maintain(state, s);
      phase = 1;
    } else if (phase == 1) {
      if (first.status != RaidRewardJournal.Status.DONE) return;
      check("Maintenance automatically reconciles existing fragment receipt", true);
      check(
          "Fragment receipt reconciliation does not issue another item",
          count(Items.PRISMARINE_SHARD) == 1);
      check(
          "Open menu refreshes and reconciled fragment disappears",
          ((ChestMenu) player.containerMenu).getContainer().getItem(4).is(Items.PAPER));
      player.closeContainer();
      missing = reserve("item", "minecraft:apple", 4);
      missing.status = RaidRewardJournal.Status.UNCERTAIN;
      journal.reconcile(player.getUUID(), 1);
      phase = 2;
    } else if (phase == 2) {
      check(
          "Missing receipt is never treated as paid",
          missing.status == RaidRewardJournal.Status.UNCERTAIN && count(Items.APPLE) == 0);
      memory = reserve("item", "minecraft:apple", 4);
      apply(memory, Items.APPLE, 4, false);
      memory.status = RaidRewardJournal.Status.UNCERTAIN;
      check("Memory-only receipt is not initially on disk", !saved(memory.id));
      journal.reconcile(player.getUUID(), 1);
      phase = 3;
    } else if (phase == 3) {
      if (memory.status != RaidRewardJournal.Status.DONE) return;
      check(
          "Existing live receipt is saved and verified without another insertion",
          saved(memory.id) && count(Items.APPLE) == 4);
      recovered = reserve("item", "minecraft:diamond", 2);
      apply(recovered, Items.DIAMOND, 2, true);
      recovered.status = RaidRewardJournal.Status.PENDING;
      for (int i = 0; i < 100; i++) journal.tick(4);
      check(
          "Automatic delivery reconciles the existing receipt without duplication",
          (recovered.status == RaidRewardJournal.Status.IN_FLIGHT
                  || recovered.status == RaidRewardJournal.Status.DONE)
              && count(Items.DIAMOND) == 2);
      journal.reconcile(player.getUUID(), 1);
      phase = 4;
    } else if (phase == 4) {
      if (recovered.status != RaidRewardJournal.Status.DONE) return;
      check(
          "Recovered PENDING receipt is acknowledged without reissuing", count(Items.DIAMOND) == 2);
      goodFile = Files.readAllBytes(playerFile);
      broken = reserve("item", "minecraft:emerald", 1);
      broken.status = RaidRewardJournal.Status.UNCERTAIN;
      Files.write(playerFile, new byte[] {1, 2, 3});
      journal.reconcile(player.getUUID(), 1);
      Files.write(playerFile, goodFile);
      phase = 5;
    } else if (phase == 5) {
      check(
          "Unreadable playerdata preserves uncertainty and grants nothing",
          broken.status == RaidRewardJournal.Status.UNCERTAIN && count(Items.EMERALD) == 0);
      int before = logs.size();
      for (int i = 0; i < 1000; i++) journal.reconcile(player.getUUID(), 1);
      check("Receipt failures do not spam logs on repeated scans", logs.size() == before);
      money = reserve("currency", "impactor:dollars", 100);
      money.status = RaidRewardJournal.Status.UNCERTAIN;
      player.addTag("shirokai_modular:" + money.id);
      target().saveAndVerify(money.id);
      journal.reconcile(player.getUUID(), 1);
      phase = 6;
    } else if (phase == 6) {
      check(
          "Currency is not auto-confirmed from native inventory receipt tags",
          money.status == RaidRewardJournal.Status.UNCERTAIN);
      manual = reserve("item", "minecraft:emerald", 3);
      for (int i = 0; i < 100; i++) journal.tick(4);
      check(
          "New ordinary rewards start automatic delivery",
          (manual.status == RaidRewardJournal.Status.IN_FLIGHT
                  || manual.status == RaidRewardJournal.Status.DONE)
              && count(Items.EMERALD) == (manual.status == RaidRewardJournal.Status.DONE ? 3 : 0));
      PendingRewardMenu.open(
          player, state, java.time.ZoneId.of("America/Sao_Paulo"), 0, () -> true, () -> {});
      journal.requestOne(player.getUUID(), manual.id);
      phase = 7;
    } else if (phase == 7) {
      if (manual.status != RaidRewardJournal.Status.DONE) return;
      check(
          "A redundant manual claim does not duplicate automatic delivery",
          count(Items.EMERALD) == 3);
      boolean stale = false;
      var menu = (ChestMenu) player.containerMenu;
      for (int slot = 0; slot < 18; slot++) {
        var lore =
            menu.getContainer().getItem(slot).get(net.minecraft.core.component.DataComponents.LORE);
        if (lore != null
            && lore.lines().stream().anyMatch(line -> line.getString().contains(manual.id)))
          stale = true;
      }
      check(
          "Ordinary delivery refreshes the open menu instead of leaving stale pending item",
          !stale);
      check(
          "Other unproven transactions remain untouched",
          missing.status == RaidRewardJournal.Status.UNCERTAIN
              && broken.status == RaidRewardJournal.Status.UNCERTAIN
              && money.status == RaidRewardJournal.Status.UNCERTAIN);
      check(
          "No false success is logged for unconfirmed transaction",
          logs.stream()
              .noneMatch(line -> line.contains(broken.id) && line.contains("Entrega: DONE")));
      finish(
          s,
          true,
          "Saved and live receipt recovery verified without reissue; missing/corrupt proofs and"
              + " currency remain uncertain; automatic delivery and receipt protection preserved");
    }
  }

  void finish(MinecraftServer server, boolean passed, String message) {
    done = true;
    var json = new com.google.gson.JsonObject();
    json.addProperty("passed", passed);
    json.addProperty("checks", checks);
    json.addProperty("message", message);
    try {
      Files.writeString(
          Path.of("receipt-recovery-results.json"),
          new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(json));
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
    server.halt(false);
  }
}
