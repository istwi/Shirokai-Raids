package com.shirokai.raids;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RaidCatalogSettings {
  static final int SPECIAL_INTERVAL = 20;
  boolean enabled = true;
  String selectionMode = "weighted";
  Map<String, Double> difficultyWeights = RaidCatalogSettings.defaultWeights();
  static final List<String> ORDER = List.of("normal", "raro", "epico", "lendario", "supremo");
  int minimumBaseStats = 480;
  int minimumOffense = 85;
  double minimumHeightMetres = 1.2;
  double maximumHeightMetres = 10.0;
  int expectedPlayers = 10;
  int estimatedDamagePerTurn = 100;
  int recentNormal = 8;
  int recentSpecial = 3;
  double shinyChance = 0.01;
  List<String> namespaces = List.of("cobblemon");
  List<String> blocked =
      List.of(
          "cobblemon:ditto",
          "cobblemon:shedinja",
          "cobblemon:smeargle",
          "cobblemon:shuckle",
          "cobblemon:wobbuffet",
          "cobblemon:clefable",
          "cobblemon:wigglytuff",
          "cobblemon:togekiss",
          "cobblemon:audino",
          "cobblemon:blissey",
          "cobblemon:meganium",
          "cobblemon:azumarill",
          "cobblemon:delcatty",
          "cobblemon:alcremie",
          "cobblemon:slurpuff",
          "cobblemon:aromatisse",
          "cobblemon:maushold",
          "cobblemon:dudunsparce",
          "cobblemon:mrmime",
          "cobblemon:mrrime");
  Map<String, Profile> profiles = RaidCatalogSettings.profiles();

  RaidCatalogSettings() {}

  static Map<String, Double> defaultWeights() {
    LinkedHashMap<String, Double> weights = new LinkedHashMap<String, Double>();
    double[] values = new double[] {30.0, 30.0, 25.0, 12.0, 3.0};
    for (int i = 0; i < ORDER.size(); ++i) {
      weights.put(ORDER.get(i), values[i]);
    }
    return weights;
  }

  boolean weighted() {
    return "weighted".equals(this.selectionMode);
  }

  private static Map<String, Profile> profiles() {
    LinkedHashMap<String, Profile> p = new LinkedHashMap<String, Profile>();
    p.put("normal", new Profile(85, 25, 128, 128, 128, 25, 1.0, 3.5, 520.0));
    p.put("raro", new Profile(90, 28, 196, 196, 116, 35, 1.1, 4.0, 560.0));
    p.put("epico", new Profile(95, 31, 252, 252, 4, 50, 1.2, 4.5, 620.0));
    p.put("lendario", new Profile(100, 31, 252, 252, 4, 65, 1.35, 5.0, 625.0));
    p.put("supremo", new Profile(100, 31, 252, 252, 4, 85, 1.5, 6.0, 700.0));
    return p;
  }

  static RaidCatalogSettings load(Path path) throws IOException {
    JsonFiles.defaultFile(path, new RaidCatalogSettings());
    RaidCatalogSettings c = JsonFiles.read(path, RaidCatalogSettings.class);
    c.validate();
    return c;
  }

  void validate() {
    RaidCatalogSettings.require(
        Set.of("weighted", "cycle").contains(this.selectionMode == null ? "" : this.selectionMode),
        "selectionMode deve ser weighted ou cycle");
    RaidCatalogSettings.require(
        this.difficultyWeights != null
            && this.difficultyWeights.keySet().equals(new HashSet<String>(ORDER)),
        "difficultyWeights exige as cinco dificuldades");
    RaidCatalogSettings.require(
        this.difficultyWeights.values().stream()
            .allMatch(v -> v != null && RaidCatalogSettings.finite(v, 0.0, 100.0)),
        "Chances devem ser números de 0 a 100");
    RaidCatalogSettings.require(
        Math.abs(
                this.difficultyWeights.values().stream().mapToDouble(Double::doubleValue).sum()
                    - 100.0)
            < 1.0E-6,
        "A soma de difficultyWeights deve ser 100");
    RaidCatalogSettings.require(
        this.minimumBaseStats >= 400
            && this.minimumBaseStats <= 720
            && this.minimumOffense >= 70
            && this.minimumOffense <= 200
            && RaidCatalogSettings.finite(this.minimumHeightMetres, 0.5, 5.0)
            && RaidCatalogSettings.finite(this.maximumHeightMetres, this.minimumHeightMetres, 30.0),
        "Filtros do catálogo inválidos");
    RaidCatalogSettings.require(
        this.expectedPlayers >= 1
            && this.expectedPlayers <= 100
            && this.estimatedDamagePerTurn >= 10
            && this.estimatedDamagePerTurn <= 1000
            && this.recentNormal >= 0
            && this.recentNormal <= 100
            && this.recentSpecial >= 0
            && this.recentSpecial <= 100
            && RaidCatalogSettings.finite(this.shinyChance, 0.0, 1.0),
        "Balanceamento do catálogo inválido");
    RaidCatalogSettings.require(
        this.namespaces != null
            && !this.namespaces.isEmpty()
            && this.namespaces.size() <= 32
            && this.namespaces.stream().allMatch(s -> s != null && s.matches("[a-z0-9_.-]+"))
            && this.blocked != null
            && this.blocked.size() <= 1000
            && this.blocked.stream()
                .allMatch(s -> s != null && s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")),
        "Lista de bloqueio/namespaces inválida");
    RaidCatalogSettings.require(
        this.profiles != null && this.profiles.keySet().equals(RaidRewardSettings.DIFFICULTIES),
        "Configure as cinco dificuldades do catálogo");
    for (Profile p : this.profiles.values()) {
      RaidCatalogSettings.require(p != null, "Perfil ausente");
      p.validate();
    }
    List<String> order = List.of("normal", "raro", "epico", "lendario", "supremo");
    for (int i = 1; i < order.size(); ++i) {
      Profile previous = this.profiles.get(order.get(i - 1));
      Profile next = this.profiles.get(order.get(i));
      RaidCatalogSettings.require(
          next.level >= previous.level
              && next.targetTurns >= previous.targetTurns
              && next.damageMultiplier >= previous.damageMultiplier,
          "Perfis devem crescer com a dificuldade");
    }
  }

  private static void require(boolean value, String message) {
    if (!value) {
      throw new IllegalArgumentException(message);
    }
  }

  private static boolean finite(double value, double min, double max) {
    return Double.isFinite(value) && value >= min && value <= max;
  }

  static final class Profile {
    int level;
    int iv;
    int offenseEv;
    int speedEv;
    int healthEv;
    int targetTurns;
    double damageMultiplier;
    double targetHeightMetres;
    double referencePower;
    String rewards = "default";

    Profile(
        int level,
        int iv,
        int offenseEv,
        int speedEv,
        int healthEv,
        int turns,
        double damage,
        double height,
        double reference) {
      this.level = level;
      this.iv = iv;
      this.offenseEv = offenseEv;
      this.speedEv = speedEv;
      this.healthEv = healthEv;
      this.targetTurns = turns;
      this.damageMultiplier = damage;
      this.targetHeightMetres = height;
      this.referencePower = reference;
    }

    void validate() {
      RaidCatalogSettings.require(
          this.level >= 1
              && this.level <= 100
              && this.iv >= 0
              && this.iv <= 31
              && this.offenseEv >= 0
              && this.offenseEv <= 252
              && this.speedEv >= 0
              && this.speedEv <= 252
              && this.healthEv >= 0
              && this.healthEv <= 252
              && this.offenseEv + this.speedEv + this.healthEv <= 510,
          "IVs/EVs/nível inválidos");
      RaidCatalogSettings.require(
          this.targetTurns >= 1
              && this.targetTurns <= 1000
              && RaidCatalogSettings.finite(this.damageMultiplier, 0.1, 5.0)
              && RaidCatalogSettings.finite(this.targetHeightMetres, 2.0, 10.0)
              && RaidCatalogSettings.finite(this.referencePower, 100.0, 1500.0)
              && this.rewards != null
              && this.rewards.matches("[a-z0-9_-]+"),
          "Perfil de boss inválido");
    }
  }
}
