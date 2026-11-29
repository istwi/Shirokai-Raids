package com.shirokai.raids;

import com.shirokai.raids.core.RaidSchedule;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class RaidConfig {
  public long intervalSeconds = 7200L;
  public int durationSeconds = 1200;
  public String dimension = "minecraft:overworld";
  public double x = 0.0;
  public double y = 80.0;
  public double z = 0.0;
  public boolean spawnConfigured = false;
  public double arenaRadius = 48.0;
  public double attackRange = 32.0;
  public int attackCooldownTicks = 40;
  public int maximumParticipants = 32;
  public int maxConcurrentPlayers = 100;
  public int bossAttackSeconds = 5;
  public int bossDamage = 10;
  public String restartPolicy = "SKIP_MISSED";
  public String menuTimeZone = "America/Sao_Paulo";
  public boolean automaticRaids = true;
  public Capture capture = new Capture();
  public float spawnYaw;
  public float spawnPitch;
  public Entry entry = new Entry();
  public int recoveryRetrySeconds = 5;
  public List<String> recoveryAuthCommands = List.of("login", "register");
  public List<Integer> warningsSeconds =
      List.of(Integer.valueOf(900), Integer.valueOf(300), Integer.valueOf(60));
  public List<String> supportedMoves =
      List.of(
          "tackle",
          "scratch",
          "pound",
          "quickattack",
          "dragonclaw",
          "dragonpulse",
          "airslash",
          "flamethrower",
          "watergun",
          "thunderbolt",
          "icebeam",
          "psychic",
          "shadowball",
          "energyball",
          "earthpower",
          "rockslide",
          "ironhead",
          "moonblast",
          "aerialace");

  public void validate() {
    if (this.recoveryRetrySeconds < 1
        || this.recoveryRetrySeconds > 300
        || this.recoveryAuthCommands == null
        || this.recoveryAuthCommands.size() > 16
        || this.recoveryAuthCommands.stream()
            .anyMatch(c -> c == null || !c.matches("[a-z0-9_.:-]{1,64}"))) {
      throw new IllegalArgumentException("Configuração de recuperação inválida");
    }
    if (this.capture == null) {
      throw new IllegalArgumentException("Captura ausente");
    }
    this.capture.validate();
    if (this.menuTimeZone == null) {
      throw new IllegalArgumentException("Fuso horário do menu ausente");
    }
    ZoneId.of(this.menuTimeZone);
    if (this.dimension == null
        || !this.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
        || this.entry == null
        || this.entry.dimension == null
        || !this.entry.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
        || !Double.isFinite(this.entry.x + this.entry.y + this.entry.z)
        || Math.abs(this.x) > 2.9999984E7
        || Math.abs(this.z) > 2.9999984E7
        || Math.abs(this.entry.x) > 2.9999984E7
        || Math.abs(this.entry.z) > 2.9999984E7
        || !Float.isFinite(this.spawnYaw)
        || !Float.isFinite(this.spawnPitch)
        || Math.abs(this.spawnPitch) > 90.0f
        || !Float.isFinite(this.entry.yaw)
        || !Float.isFinite(this.entry.pitch)
        || Math.abs(this.entry.pitch) > 90.0f) {
      throw new IllegalArgumentException("Dimensão, posição ou orientação inválida");
    }
    RaidSchedule.next(0L, this.intervalSeconds);
    if (this.durationSeconds < 30
        || this.durationSeconds > 7200
        || !Double.isFinite(this.x + this.y + this.z)
        || !Double.isFinite(this.arenaRadius)
        || this.arenaRadius < 8.0
        || this.arenaRadius > 128.0
        || !Double.isFinite(this.attackRange)
        || this.attackRange < 1.0
        || this.attackRange > this.arenaRadius
        || this.attackCooldownTicks < 10
        || this.attackCooldownTicks > 1200
        || this.maximumParticipants < 1
        || this.maximumParticipants > 100
        || this.maxConcurrentPlayers < 1
        || this.maxConcurrentPlayers > 100
        || this.bossAttackSeconds < 1
        || this.bossAttackSeconds > 120
        || this.bossDamage < 1
        || this.bossDamage > 1000
        || !List.of("SKIP_MISSED", "START_ONCE").contains(this.restartPolicy)
        || this.supportedMoves == null
        || this.supportedMoves.isEmpty()
        || this.warningsSeconds == null
        || this.warningsSeconds.stream().anyMatch(s -> s == null || s < 1 || s > 31536000)) {
      throw new IllegalArgumentException("config.json: valores fora dos limites de segurança");
    }
  }

  public static final class Capture {
    public boolean enabled = true;
    public int firstPlaceBalls = 5;
    public int podiumBalls = 3;
    public int participantBalls = 1;
    public int durationSeconds = 120;
    @Deprecated public double chancePerThrow = 0.02;
    public double normalChancePerThrow = 0.25;
    public double specialChancePerThrow = 0.05;

    public double chanceForBoss(Boss boss) {
      return switch (boss.difficulty) {
        case "lendario", "supremo" -> this.specialChancePerThrow;
        default -> this.normalChancePerThrow;
      };
    }

    public void validate() {
      if (this.firstPlaceBalls < 1
          || this.firstPlaceBalls > 64
          || this.podiumBalls < 1
          || this.podiumBalls > 64
          || this.participantBalls < 1
          || this.participantBalls > 64
          || this.durationSeconds != 120
          || !Double.isFinite(this.normalChancePerThrow)
          || this.normalChancePerThrow <= 0.0
          || this.normalChancePerThrow > 1.0
          || !Double.isFinite(this.specialChancePerThrow)
          || this.specialChancePerThrow <= 0.0
          || this.specialChancePerThrow > 1.0
          || !Double.isFinite(this.chancePerThrow)
          || this.chancePerThrow <= 0.0
          || this.chancePerThrow > 1.0) {
        throw new IllegalArgumentException("Configuração da captura inválida");
      }
    }

    public int ballsForRank(int rank) {
      if (rank < 1) {
        throw new IllegalArgumentException("Posição inválida");
      }
      return rank == 1
          ? this.firstPlaceBalls
          : (rank <= 3 ? this.podiumBalls : this.participantBalls);
    }
  }

  public static final class Entry {
    public boolean configured;
    public String dimension = "minecraft:overworld";
    public double x;
    public double y = 80.0;
    public double z;
    public float yaw;
    public float pitch;
  }

  public static final class Reward {
    public String item = "minecraft:diamond";
    public int minimum = 1;
    public int maximum = 3;
    public int weight = 1;

    public Reward() {}

    public Reward(String item, int minimum, int maximum, int weight) {
      this.item = item;
      this.minimum = minimum;
      this.maximum = maximum;
      this.weight = weight;
    }
  }

  public static final class RewardTier {
    public String id;
    public double minimumContribution;
    public Map<String, Integer> rarityChances;

    public RewardTier() {}

    public RewardTier(String id, double minimum, int common, int rare, int epic, int legendary) {
      this.id = id;
      this.minimumContribution = minimum;
      this.rarityChances =
          Map.of("common", common, "rare", rare, "epic", epic, "legendary", legendary);
    }
  }

  public static final class Rewards {
    public double minimumContribution = 0.01;
    public int maximumItems = 64;
    public List<Reward> items = List.of(new Reward());
    public int rollsPerPlayer = 1;
    public List<RewardTier> tiers;
    public Map<String, List<Reward>> itemPools;

    public static Rewards defaults() {
      Rewards table = new Rewards();
      table.items = List.of();
      table.tiers =
          List.of(
              new RewardTier("bronze", 0.01, 70, 25, 4, 1),
              new RewardTier("silver", 0.1, 55, 33, 10, 2),
              new RewardTier("gold", 0.25, 40, 40, 16, 4),
              new RewardTier("diamond", 0.5, 20, 45, 25, 10));
      table.itemPools =
          Map.of(
              "common",
              List.of(new Reward("minecraft:iron_ingot", 2, 8, 100)),
              "rare",
              List.of(new Reward("minecraft:diamond", 1, 3, 100)),
              "epic",
              List.of(new Reward("minecraft:netherite_scrap", 1, 2, 100)),
              "legendary",
              List.of(new Reward("minecraft:netherite_ingot", 1, 1, 100)));
      return table;
    }

    public List<Reward> configuredItems() {
      return this.tiers == null
          ? this.items
          : this.itemPools.values().stream().flatMap(Collection::stream).toList();
    }

    public void validate() {
      if (!Double.isFinite(this.minimumContribution)
          || this.minimumContribution < 0.0
          || this.minimumContribution > 1.0
          || this.maximumItems < 1
          || this.maximumItems > 256
          || this.rollsPerPlayer < 1
          || this.rollsPerPlayer > 32) {
        throw new IllegalArgumentException("Tabela de recompensas inválida");
      }
      if (this.tiers == null) {
        if (this.itemPools != null) {
          throw new IllegalArgumentException("itemPools requer tiers");
        }
        Rewards.validateItems(this.items);
        return;
      }
      if (this.tiers.isEmpty()
          || this.tiers.size() > 16
          || this.itemPools == null
          || this.itemPools.isEmpty()
          || this.itemPools.size() > 16) {
        throw new IllegalArgumentException("Faixas/pools inválidos");
      }
      for (Map.Entry<String, List<Reward>> pool : this.itemPools.entrySet()) {
        if (pool.getKey() == null || !pool.getKey().matches("[a-z0-9_-]+")) {
          throw new IllegalArgumentException("Raridade inválida");
        }
        Rewards.validateItems(pool.getValue());
      }
      double previous = -1.0;
      HashSet<String> ids = new HashSet<String>();
      for (RewardTier tier : this.tiers) {
        if (tier == null
            || tier.id == null
            || !tier.id.matches("[a-z0-9_-]+")
            || !ids.add(tier.id)
            || !Double.isFinite(tier.minimumContribution)
            || tier.minimumContribution < 0.0
            || tier.minimumContribution > 1.0
            || tier.minimumContribution <= previous
            || tier.rarityChances == null
            || !tier.rarityChances.keySet().equals(this.itemPools.keySet())
            || tier.rarityChances.values().stream().anyMatch(w -> w == null || w < 0 || w > 100)
            || tier.rarityChances.values().stream().mapToInt(Integer::intValue).sum() != 100) {
          throw new IllegalArgumentException("Faixa ou probabilidades inválidas");
        }
        previous = tier.minimumContribution;
      }
      if (this.tiers.getFirst().minimumContribution > this.minimumContribution) {
        throw new IllegalArgumentException("Primeira faixa não cobre a contribuição mínima");
      }
    }

    private static void validateItems(List<Reward> entries) {
      if (entries == null || entries.isEmpty() || entries.size() > 100) {
        throw new IllegalArgumentException("Pool de itens inválido");
      }
      for (Reward item : entries) {
        if (item != null
            && item.item != null
            && !item.item.equals("minecraft:air")
            && item.item.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
            && item.minimum >= 1
            && item.maximum >= item.minimum
            && item.maximum <= 64
            && item.weight >= 1
            && item.weight <= 100000) continue;
        throw new IllegalArgumentException("Item de recompensa inválido");
      }
    }
  }

  public static final class Boss {
    public String id = "rayquaza";
    public String species = "rayquaza";
    public String form = "";
    public String name = "Rayquaza — Raid";
    public int level = 100;
    public long hp = 10000000L;
    public boolean shiny = false;
    public float scale = 2.0f;
    public double damageMultiplier = 1.0;
    public String rewards = "default";
    public String difficulty = "normal";
    public int iv = -1;
    public int offenseEv = 0;
    public int speedEv = 0;
    public int healthEv = 0;
    public boolean strongPhysical = true;
    public boolean competitiveNature = false;
    public List<String> moves = List.of();
    public RaidEventPlan event;

    public void validate() {
      if (this.id == null
          || !this.id.matches("[a-z0-9_-]+")
          || this.species == null
          || !this.species.matches("[a-z0-9_:.-]+")
          || this.form == null
          || !this.form.matches("[a-zA-Z0-9_-]*")
          || this.name == null
          || this.name.isBlank()
          || this.level < 1
          || this.level > 100
          || this.hp < 1L
          || this.hp > 1000000000000L
          || !Float.isFinite(this.scale)
          || (double) this.scale < 0.5
          || this.scale > 5.0f
          || !Double.isFinite(this.damageMultiplier)
          || this.damageMultiplier < 0.0
          || this.damageMultiplier > 100.0
          || this.iv < -1
          || this.iv > 31
          || this.offenseEv < 0
          || this.offenseEv > 252
          || this.speedEv < 0
          || this.speedEv > 252
          || this.healthEv < 0
          || this.healthEv > 252
          || this.offenseEv + this.speedEv + this.healthEv > 510
          || this.moves == null
          || this.moves.size() > 4
          || new HashSet<String>(this.moves).size() != this.moves.size()
          || this.moves.stream().anyMatch(m -> m == null || !m.matches("[a-z0-9]+"))
          || this.difficulty == null
          || !RaidRewardSettings.DIFFICULTIES.contains(this.difficulty)
          || this.rewards == null
          || !this.rewards.matches("[a-z0-9_-]+")) {
        throw new IllegalArgumentException("Boss inválido: " + this.id);
      }
    }
  }
}
