package com.shirokai.raids;

import com.shirokai.raids.core.RaidDamageTracker;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

public final class AutomaticEventsIntegration implements ModInitializer {
  int ticks, checks;
  boolean done;
  MinecraftServer server;
  ShirokaiRaids mod;
  RaidState state;
  ServerPlayer player;
  RaidConfig.Boss lastBoss;
  final List<String> assertions = new ArrayList<>(), messages = new ArrayList<>();

  void check(boolean value, String text) {
    checks++;
    if (!value) throw new AssertionError(text);
    assertions.add(text);
  }

  int command(String input) throws Exception {
    return server.getCommands().getDispatcher().execute(input, server.createCommandSourceStack());
  }

  long arceus() {
    return messages.stream().filter(m -> m.contains("Arceus")).count();
  }

  RaidAutomaticEvents.Config configure(double chance, String id) throws Exception {
    var config = new RaidAutomaticEvents.Config();
    config.enabled = true;
    config.chancePercent = chance;
    config.events.forEach((key, r) -> r.enabled = key.equals(id));
    var path = Path.of("config/shirokai-raids/events.json");
    var json = JsonFiles.read(path, com.google.gson.JsonObject.class);
    json.add("automatic", new com.google.gson.Gson().toJsonTree(config));
    JsonFiles.write(path, json);
    check(
        command("raidadmin evento reload") == 1,
        "Automatic config reload: " + chance + "% / " + id);
    return config;
  }

  String win() throws Exception {
    check(
        command("raidadmin iniciar normal") == 1, "Native raid starts for completion opportunity");
    var active = RaidEvents.get(mod, "active");
    return winActive(active);
  }

  String winActive(Object active) {
    String id = (String) RaidEvents.get(active, "id");
    lastBoss = (RaidConfig.Boss) RaidEvents.get(active, "definition");
    var damage = (RaidDamageTracker) RaidEvents.get(active, "damage");
    damage.record(
        player.getUUID(), "AutoProbe", UUID.randomUUID(), lastBoss.hp, System.currentTimeMillis());
    RaidEvents.call(
        mod,
        "finish",
        new Class<?>[] {RaidArchive.Outcome.class, String.class},
        RaidArchive.Outcome.VICTORY,
        "");
    if (RaidEvents.get(mod, "victory") != null)
      RaidEvents.call(mod, "cancelVictory", new Class<?>[0]);
    return id;
  }

  void process(RaidAutomaticEvents.Config cfg) {
    RaidAutomaticEvents.process(mod, System.currentTimeMillis(), cfg);
  }

  void eventTick(long now) throws Exception {
    var m = RaidEvents.class.getDeclaredMethod("tick", ShirokaiRaids.class, long.class);
    m.setAccessible(true);
    m.invoke(null, mod, now);
  }

  void run() throws Exception {
    mod = RaidEvents.mod();
    state = RaidEvents.state(mod);
    var cfg = (RaidConfig) RaidEvents.get(mod, "config");
    cfg.spawnConfigured = true;
    cfg.automaticRaids = false;
    cfg.x = 0;
    cfg.y = 200;
    cfg.z = 0;
    cfg.maxConcurrentPlayers = 1;
    player = new ItemRewardsIntegration().add(server, UUID.randomUUID());
    player.setPos(100, 200, 100);
    var zero = configure(0, "shiny");
    long before = arceus();
    String zeroRaid = win();
    check(
        state.events.automatic.pendingRaid.equals(zeroRaid),
        "Original finish transaction records one durable pending opportunity");
    var path = server.getWorldPath(LevelResource.ROOT).resolve("data/shirokai-raids/state.json");
    var saved = JsonFiles.read(path, RaidState.class);
    check(
        saved.events.automatic.pendingRaid.equals(zeroRaid)
            && saved.events.automatic.snapshot.chancePercent == 0,
        "Opportunity/config snapshot are saved with victory before announcement");
    process(zero);
    check(
        !state.events.next.configured()
            && state.events.automatic.lastProcessedRaid.equals(zeroRaid),
        "Zero percent creates no event and consumes opportunity once");
    for (int i = 0; i < 100; i++) process(zero);
    check(arceus() == before, "Failed draw has no extra public messages or repeated attempts");
    var sure = configure(100, "shiny");
    String id = win();
    var origin = new RaidState.ReturnPosition("minecraft:overworld", 100, 200, 100, 0, 0);
    origin.raid = id;
    state.returns.put(player.getUUID().toString(), origin);
    process(sure);
    check(
        state.events.automatic.pendingRaid.equals(id) && !state.events.next.configured(),
        "Pending return blocks automatic selection/announcement");
    state.returns.clear();
    var grant = new RaidState.CaptureGrant();
    grant.id = UUID.randomUUID().toString();
    grant.raid = id;
    grant.player = player.getUUID().toString();
    grant.boss = JsonFiles.copy(lastBoss, RaidConfig.Boss.class);
    grant.arena = new RaidState.ReturnPosition("minecraft:overworld", 0, 200, 0, 0, 0);
    grant.radius = 48;
    grant.remaining = 1;
    grant.durationSeconds = 120;
    grant.chance = .25;
    grant.expiresAt = System.currentTimeMillis() + 120000;
    state.captures.put(grant.id, grant);
    process(sure);
    check(
        !state.events.next.configured() && state.events.automatic.pendingRaid.equals(id),
        "Unfinished capture opportunity also blocks automatic draw");
    state.captures.clear();
    long scheduledAt = state.nextRaid;
    before = arceus();
    process(sure);
    check(
        state.events.next.shiny == .1 && state.events.automatic.pendingRaid.isEmpty(),
        "Successful draw reserves exactly the enabled Sorte Shiny preset");
    check(
        RaidEvents.get(mod, "active") == null && state.nextRaid == scheduledAt,
        "Selection does not spawn an extra raid or change normal schedule");
    check(
        arceus() == before + 1
            && messages.stream().anyMatch(m -> m.contains("Arceus") && m.contains("Sorte Shiny")),
        "One short Arceus announcement follows durable event reservation");
    for (int i = 0; i < 100; i++) process(sure);
    check(
        arceus() == before + 1, "Hundreds of following ticks cannot reroll or repeat announcement");
    saved = JsonFiles.read(path, RaidState.class);
    saved.validate();
    check(
        saved.events.next.shiny == .1 && saved.events.automatic.lastProcessedRaid.equals(id),
        "Reserved modifier and consumed opportunity survive state serialization");
    command("raidadmin evento cancelar");
    win();
    command("raidadmin evento token 3");
    before = arceus();
    process(sure);
    check(
        state.events.next.tokens == 3 && state.events.next.shiny == -1 && arceus() == before,
        "Staff manual programming is preserved without automatic overwrite");
    command("raidadmin evento cancelar");
    var disabled = configure(100, "");
    win();
    before = arceus();
    process(disabled);
    check(
        !state.events.next.configured() && arceus() == before,
        "All disabled presets result in no event without public spam");
    var fixed = configure(1, "shiny");
    String fixedId = win();
    var uuid = UUID.fromString(fixedId);
    boolean expected =
        new Random(uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits() ^ 0x415243455553L)
                .nextDouble()
            < .01;
    sure = configure(100, "shiny");
    check(
        state.events.automatic.snapshot.chancePercent == 1,
        "Changing config cannot escalate an already-snapshotted one-percent draw");
    process(sure);
    check(
        state.events.next.configured() == expected,
        "Outcome still uses one percent after reload to one hundred");
    check(
        state.events.automatic.pendingRaid.isEmpty(),
        "Fixed chance opportunity cannot be reattempted after result");
    command("raidadmin evento cancelar");
    sure = configure(100, "shiny");
    win();
    var newlyDisabled = configure(100, "ivs");
    before = arceus();
    process(newlyDisabled);
    check(
        !state.events.next.configured() && arceus() == before,
        "Disabling a preset immediately removes it even from a pending snapshot");
    sure = configure(100, "shiny");
    win();
    command("raidadmin evento cancelar");
    process(sure);
    check(
        !state.events.next.configured() && state.events.automatic.pendingRaid.isEmpty(),
        "Staff cancellation cancels the pending automatic opportunity too");
    var voteCfg = configure(100, "votacao");
    win();
    before = arceus();
    process(voteCfg);
    check(
        state.events.vote != null
            && state.events.vote.options.size() >= 2
            && state.events.vote.options.size() <= 3,
        "Automatic Voz dos Treinadores generates actual eligible species options");
    check(
        arceus() == before + 1 && messages.getLast().contains("Voz dos Treinadores"),
        "Automatic voting announces only one short themed message");
    String winner = state.events.vote.options.getFirst();
    check(
        server
                .getCommands()
                .getDispatcher()
                .execute("raid votar 1", player.createCommandSourceStack().withPermission(0))
            == 1,
        "Ordinary player can vote in automatically opened election");
    state.events.vote.ends = System.currentTimeMillis() - 1;
    eventTick(System.currentTimeMillis());
    check(
        state.events.vote == null && state.events.next.species.equals(winner),
        "Automatic vote reserves winner for the normal next raid");
    command("raidadmin evento cancelar");
    var duoCfg = configure(100, "dupla");
    win();
    process(duoCfg);
    check(
        state.events.next.duo
            && state.events.next.rarity.isEmpty()
            && state.events.next.secondRarity.isEmpty(),
        "Automatic Desafio Duplo uses random bosses/rarities");
    command("raidadmin iniciar");
    winActive(RaidEvents.get(mod, "active"));
    check(
        state.events.second != null && state.events.automatic.pendingRaid.isEmpty(),
        "First duo victory does not open another automatic event opportunity");
    long now = System.currentTimeMillis();
    eventTick(now);
    eventTick(now + 31000);
    check(
        RaidEvents.get(mod, "active") != null,
        "Existing safe second-stage startup remains available");
    String last = winActive(RaidEvents.get(mod, "active"));
    check(
        state.events.automatic.pendingRaid.equals(last),
        "Final duo victory records a single automatic opportunity after the full challenge");
    command("raidadmin evento cancelar");
    var expiredCfg = configure(100, "shiny");
    command("raidadmin iniciar normal");
    var expiring = RaidEvents.get(mod, "active");
    var expDamage = (RaidDamageTracker) RaidEvents.get(expiring, "damage");
    expDamage.record(player.getUUID(), "P", UUID.randomUUID(), 1, System.currentTimeMillis());
    RaidEvents.call(
        mod,
        "finish",
        new Class<?>[] {RaidArchive.Outcome.class, String.class},
        RaidArchive.Outcome.TIMEOUT,
        "");
    check(
        !state.events.automatic.pendingRaid.isEmpty(),
        "Natural timeout with participation also receives one fixed chance");
    process(expiredCfg);
    check(
        state.events.next.shiny == .1,
        "Timeout opportunity reserves next event after safe return phase");
    command("raidadmin evento cancelar");
    command("raidadmin iniciar normal");
    var cancelled = RaidEvents.get(mod, "active");
    ((RaidDamageTracker) RaidEvents.get(cancelled, "damage"))
        .record(player.getUUID(), "P", UUID.randomUUID(), 1, System.currentTimeMillis());
    RaidEvents.call(
        mod,
        "finish",
        new Class<?>[] {RaidArchive.Outcome.class, String.class},
        RaidArchive.Outcome.CANCELLED,
        "");
    check(
        state.events.automatic.pendingRaid.isEmpty(),
        "Administrative cancellation does not manufacture extra event draws");
    var invalid =
        JsonFiles.read(
            Path.of("config/shirokai-raids/events.json"), com.google.gson.JsonObject.class);
    invalid.getAsJsonObject("automatic").addProperty("chancePercent", 101);
    JsonFiles.write(Path.of("config/shirokai-raids/events.json"), invalid);
    check(
        command("raidadmin evento reload") == 0,
        "Out-of-range automatic chance is rejected on reload");
    configure(1, "shiny");
    RaidEvents.save(mod);
  }

  public void onInitialize() {
    ServerMessageEvents.GAME_MESSAGE.register((s, m, o) -> messages.add(m.getString()));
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
          result.add("assertions", new com.google.gson.Gson().toJsonTree(assertions));
          try {
            Files.writeString(
                Path.of("automatic-events-results.json"),
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(result));
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
          s.halt(false);
        });
  }
}
