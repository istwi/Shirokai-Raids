package com.shirokai.raids;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

public final class AutomaticControlIntegration implements ModInitializer {
  int ticks, checks;
  boolean done;
  MinecraftServer server;
  ShirokaiRaids mod;
  RaidState state;
  final List<String> names = new ArrayList<>(), broadcasts = new ArrayList<>();

  void check(boolean ok, String message) {
    checks++;
    if (!ok) throw new AssertionError(message);
    names.add(message);
  }

  int command(String command) throws Exception {
    return server.getCommands().getDispatcher().execute(command, server.createCommandSourceStack());
  }

  RaidEvents.Settings settings() throws Exception {
    var f = RaidEvents.class.getDeclaredField("settings");
    f.setAccessible(true);
    return (RaidEvents.Settings) f.get(null);
  }

  void pending() {
    var a = state.events.automatic;
    a.pendingRaid = UUID.randomUUID().toString();
    a.pendingAt = System.currentTimeMillis();
    a.snapshot = new RaidAutomaticEvents.Config();
  }

  void run() throws Exception {
    mod = RaidEvents.mod();
    state = RaidEvents.state(mod);
    Path file = Path.of("config/shirokai-raids/events.json");
    var json = JsonFiles.read(file, com.google.gson.JsonObject.class);
    json.getAsJsonObject("automatic").addProperty("enabled", true);
    json.getAsJsonObject("automatic").addProperty("chancePercent", 1.0);
    json.getAsJsonObject("automatic").addProperty("customNote", "preservar");
    json.addProperty("customRoot", "não apagar");
    JsonFiles.write(file, json);
    check(
        command("raidadmin evento reload") == 1,
        "Existing automatic config loaded for command tests");
    var dispatcher = server.getCommands().getDispatcher();
    var suggestions =
        dispatcher
            .getCompletionSuggestions(
                dispatcher.parse("raidadmin evento automatico ", server.createCommandSourceStack()))
            .join()
            .getList()
            .stream()
            .map(x -> x.getText())
            .toList();
    check(
        suggestions.equals(List.of("ligar", "pausar", "status")),
        "TAB exposes ligar, pausar and status");
    var player = new ItemRewardsIntegration().add(server, UUID.randomUUID());
    player.setPos(100, 200, 100);
    for (var operation : List.of("pausar", "ligar", "status"))
      try {
        dispatcher.execute(
            "raidadmin evento automatico " + operation,
            player.createCommandSourceStack().withPermission(0));
        throw new AssertionError("Permission bypass: " + operation);
      } catch (com.mojang.brigadier.exceptions.CommandSyntaxException expected) {
        check(true, "Ordinary player cannot use " + operation);
      }
    long before = broadcasts.size();
    check(
        command("raidadmin evento automatico status") == 1
            && command("raidadmin evento automatico") == 1,
        "Explicit and default status commands work for console/staff");
    check(broadcasts.size() == before, "Status replies are private, with native chat prefix");
    state.events.next.shiny = .1;
    long seed = state.events.next.seed;
    var vote = new RaidEventState.Vote();
    vote.options = List.of("cobblemon:charizard", "cobblemon:gyarados");
    vote.ends = System.currentTimeMillis() + 60000;
    state.events.vote = vote;
    pending();
    String pendingRaid = state.events.automatic.pendingRaid;
    RaidEvents.save(mod);
    before = broadcasts.size();
    check(command("raidadmin evento automatico pausar") == 1, "Pause command succeeds");
    check(!settings().automatic.enabled, "Pause disables only automatic selection in memory");
    var paused = JsonFiles.read(file, com.google.gson.JsonObject.class);
    check(
        !paused.getAsJsonObject("automatic").get("enabled").getAsBoolean(),
        "Pause persists automatic.enabled=false in events.json");
    check(
        paused.get("customRoot").getAsString().equals("não apagar")
            && paused
                .getAsJsonObject("automatic")
                .get("customNote")
                .getAsString()
                .equals("preservar"),
        "Unknown/custom configuration fields are preserved");
    var expected = json.deepCopy();
    expected.getAsJsonObject("automatic").addProperty("enabled", false);
    check(
        paused.equals(expected),
        "Pause changes only the enabled flag, not chance, presets or display settings");
    check(
        state.events.next.shiny == .1
            && state.events.next.seed == seed
            && state.events.vote == vote,
        "Already-reserved event and current voting are preserved");
    check(
        state.events.automatic.pendingRaid.isEmpty()
            && state.events.automatic.lastProcessedRaid.equals(pendingRaid),
        "Pause discards an unrolled opportunity instead of accumulating it");
    check(broadcasts.size() == before, "Pause sends no global chat announcement");
    var disk =
        JsonFiles.read(
            server.getWorldPath(LevelResource.ROOT).resolve("data/shirokai-raids/state.json"),
            RaidState.class);
    check(
        disk.events.automatic.pendingRaid.isEmpty() && disk.events.next.shiny == .1,
        "Pending cancellation and reserved event survive state save");
    check(
        command("raidadmin evento reload") == 1 && !settings().automatic.enabled,
        "Reload does not undo the saved pause");
    check(
        command("raidadmin evento automatico ligar") == 1 && settings().automatic.enabled,
        "Enable resumes the feature");
    check(
        JsonFiles.read(file, com.google.gson.JsonObject.class)
            .getAsJsonObject("automatic")
            .get("enabled")
            .getAsBoolean(),
        "Enable persists automatic.enabled=true");
    check(
        settings().automatic.chancePercent == 1 && state.events.automatic.pendingRaid.isEmpty(),
        "Enable retains fixed one percent without a catch-up opportunity");
    check(
        state.events.next.shiny == .1 && state.events.vote == vote,
        "Enable also preserves reservation and open vote");
    state.events.vote = null;
    RaidEvents.save(mod);
    var cfg = (RaidConfig) RaidEvents.get(mod, "config");
    cfg.spawnConfigured = true;
    cfg.automaticRaids = false;
    cfg.x = 0;
    cfg.y = 200;
    cfg.z = 0;
    cfg.maxConcurrentPlayers = 1;
    check(
        command("raidadmin iniciar normal") == 1,
        "Reserved raid starts through existing lifecycle");
    Object active = RaidEvents.get(mod, "active");
    var boss = (RaidConfig.Boss) RaidEvents.get(active, "definition");
    before = broadcasts.size();
    command("raidadmin evento automatico pausar");
    check(
        RaidEvents.get(mod, "active") == active
            && ((RaidConfig.Boss) RaidEvents.get(active, "definition")).event.shiny == .1,
        "Pause does not cancel or alter an active event raid");
    check(broadcasts.size() == before, "Pausing during combat produces only private feedback");
    ((com.shirokai.raids.core.RaidDamageTracker) RaidEvents.get(active, "damage"))
        .record(
            player.getUUID(),
            "ControlProbe",
            UUID.randomUUID(),
            boss.hp,
            System.currentTimeMillis());
    RaidEvents.call(
        mod,
        "finish",
        new Class<?>[] {RaidArchive.Outcome.class, String.class},
        RaidArchive.Outcome.VICTORY,
        "");
    RaidEvents.call(mod, "cancelVictory", new Class<?>[0]);
    check(
        state.events.automatic.pendingRaid.isEmpty(),
        "Raid completed while paused does not add a lottery opportunity");
    command("raidadmin evento automatico ligar");
    check(
        state.events.automatic.pendingRaid.isEmpty(),
        "Resuming does not replay completions from the paused period");
    pending();
    String legitimate = state.events.automatic.pendingRaid;
    RaidEvents.save(mod);
    command("raidadmin evento automatico ligar");
    check(
        state.events.automatic.pendingRaid.equals(legitimate),
        "Repeated enable while already active does not cancel a legitimate pending draw");
    // Test a real configuration write failure where supported, restoring permissions before
    // continuing.
    var permissions = Files.getPosixFilePermissions(file.getParent());
    var readonly =
        EnumSet.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ,
            PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ,
            PosixFilePermission.OTHERS_EXECUTE);
    try {
      Files.setPosixFilePermissions(file.getParent(), readonly);
      if (!Files.isWritable(file.getParent())) {
        check(
            command("raidadmin evento automatico pausar") == 0,
            "Read-only configuration rejects pause instead of claiming a saved change");
        check(
            settings().automatic.enabled && state.events.automatic.pendingRaid.equals(legitimate),
            "Failed config write preserves running setting and pending state");
      }
    } finally {
      Files.setPosixFilePermissions(file.getParent(), permissions);
    }
    // An unreloaded disk edit must not cause an idempotent pause to be lost on restart.
    command("raidadmin evento automatico pausar");
    var edit = JsonFiles.read(file, com.google.gson.JsonObject.class);
    edit.getAsJsonObject("automatic").addProperty("enabled", true);
    JsonFiles.write(file, edit);
    command("raidadmin evento automatico pausar");
    check(
        !JsonFiles.read(file, com.google.gson.JsonObject.class)
            .getAsJsonObject("automatic")
            .get("enabled")
            .getAsBoolean(),
        "Repeated pause also repairs a conflicting unreloaded enabled flag on disk");
    check(
        settings().automatic.chancePercent == 1,
        "No control operation escalates or resets the configured one-percent chance");
    RaidEvents.save(mod);
  }

  public void onInitialize() {
    ServerMessageEvents.GAME_MESSAGE.register((s, m, o) -> broadcasts.add(m.getString()));
    ServerTickEvents.END_SERVER_TICK.register(
        s -> {
          if (done || ++ticks != 40) return;
          done = true;
          server = s;
          var result = new com.google.gson.JsonObject();
          try {
            run();
            result.addProperty("passed", true);
          } catch (Throwable e) {
            e.printStackTrace();
            result.addProperty("passed", false);
            result.addProperty("error", e.toString());
          }
          result.addProperty("checks", checks);
          result.add("assertions", new com.google.gson.Gson().toJsonTree(names));
          try {
            Files.writeString(
                Path.of("automatic-control-results.json"),
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(result));
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
          s.halt(false);
        });
  }
}
