package com.shirokai.raids;

import com.shirokai.raids.core.RaidRewardManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class RaidRewardOdds {
  RaidRewardOdds() {}

  static Result calculate(
      RaidRewardSettings settings,
      String difficulty,
      String boss,
      Scope scope,
      int rank,
      double contribution,
      RaidConfig.Rewards legacy) {
    if (rank < 1 || !RaidRewardSettings.probability(contribution)) {
      throw new IllegalArgumentException("Simulação inválida");
    }
    RaidRewardSettings.Override override = settings.bosses.values.get(boss);
    String effective =
        override != null && override.difficulty != null ? override.difficulty : difficulty;
    RaidRewardSettings.Difficulty d = settings.difficulties.values.get(effective);
    if (d == null) {
      throw new IllegalArgumentException("Dificuldade desconhecida");
    }
    double multiplier =
        d.quantityMultiplier * (override == null ? 1.0 : override.quantityMultiplier);
    List<Double> top = settings.top3.chances.get(effective);
    if (scope == Scope.LEGACY) {
      return RaidRewardOdds.legacy(
          legacy, contribution, settings.integrations.legacyItems, effective, multiplier, top);
    }
    List<RaidRewardSettings.Reward> pool =
        scope == Scope.GENERAL
            ? settings.general.pools.get(
                override != null && override.general != null ? override.general : d.general)
            : settings.special.pools.get(
                override != null && override.special != null ? override.special : d.special);
    boolean qualifies =
        contribution > 0.0 && contribution >= settings.integrations.minimumContribution;
    int total =
        pool.stream()
            .filter(r -> RaidRewardJournal.eligible(r, contribution, rank))
            .mapToInt(r -> r.weight)
            .sum();
    ArrayList<Line> lines = new ArrayList<Line>();
    for (RaidRewardSettings.Reward r2 : pool) {
      boolean eligible;
      boolean bl =
          eligible =
              qualifies
                  && RaidRewardJournal.eligible(r2, contribution, rank)
                  && (scope == Scope.GENERAL || rank <= 3);
      double selection =
          scope == Scope.GENERAL
              ? 1.0
              : (total == 0 || !RaidRewardJournal.eligible(r2, contribution, rank)
                  ? 0.0
                  : (double) r2.weight / (double) total);
      double gate = scope == Scope.GENERAL ? 1.0 : (rank <= 3 ? top.get(rank - 1) : 0.0);
      double chance =
          settings.integrations.enabled && eligible ? r2.chance * selection * gate : 0.0;
      long min =
          RaidRewardSettings.scopedScaledAmount(
                  scope == Scope.GENERAL ? "general" : "special",
                  r2,
                  r2.minimum,
                  contribution,
                  multiplier,
                  settings.integrations.maximumAmount)
              .longValueExact();
      long max =
          RaidRewardSettings.scopedScaledAmount(
                  scope == Scope.GENERAL ? "general" : "special",
                  r2,
                  r2.maximum,
                  contribution,
                  multiplier,
                  settings.integrations.maximumAmount)
              .longValueExact();
      lines.add(
          new Line(
              r2.id,
              r2.type,
              r2.reference,
              Integer.toString(r2.rarity),
              chance,
              r2.chance,
              selection,
              min,
              max,
              eligible,
              Math.max(settings.integrations.minimumContribution, r2.minimumContribution),
              r2.maximumRank));
    }
    return RaidRewardOdds.result(
        effective,
        multiplier,
        top,
        lines,
        scope != Scope.GENERAL,
        1,
        settings.integrations.enabled,
        scope == Scope.GENERAL
            ? "Por vitória; sorteios independentes"
            : "Por vitória e posição; antes de duplicatas");
  }

  private static Result legacy(
      RaidConfig.Rewards table,
      double contribution,
      boolean enabled,
      String difficulty,
      double multiplier,
      List<Double> top) {
    if (table == null) {
      return RaidRewardOdds.result(
          difficulty,
          multiplier,
          top,
          List.of(),
          true,
          0,
          enabled,
          "Nenhuma tabela de itens vinculada");
    }
    boolean eligible = contribution > 0.0 && contribution >= table.minimumContribution;
    RaidConfig.RewardTier tier = null;
    if (table.tiers != null) {
      for (RaidConfig.RewardTier t : table.tiers) {
        if (!(contribution >= t.minimumContribution)) continue;
        tier = t;
      }
    }
    if (table.tiers != null && tier == null) {
      tier = table.tiers.getFirst();
    }
    int rolls =
        eligible && enabled
            ? (tier == null
                ? RaidRewardManager.rolls(contribution, table.minimumContribution)
                : table.rollsPerPlayer)
            : 0;
    ArrayList<Line> lines = new ArrayList<Line>();
    if (tier == null) {
      RaidRewardOdds.addLegacy(
          lines, table.items, "legacy", 1.0, eligible && enabled, table.minimumContribution);
    } else {
      for (Map.Entry<String, Integer> e :
          new TreeMap<String, Integer>(tier.rarityChances).entrySet()) {
        RaidRewardOdds.addLegacy(
            lines,
            table.itemPools.get(e.getKey()),
            e.getKey(),
            (double) e.getValue().intValue() / 100.0,
            eligible && enabled,
            table.minimumContribution);
      }
    }
    return RaidRewardOdds.result(
        difficulty,
        multiplier,
        top,
        lines,
        true,
        rolls,
        enabled,
        "Por sorteio; até " + rolls + " sorteio(s), limite " + table.maximumItems + " itens");
  }

  private static void addLegacy(
      List<Line> lines,
      List<RaidConfig.Reward> items,
      String rarity,
      double chance,
      boolean eligible,
      double minimumContribution) {
    if (items == null) {
      return;
    }
    int total = items.stream().mapToInt(r -> r.weight).sum();
    int index = 0;
    for (RaidConfig.Reward r2 : items) {
      double selection = total == 0 ? 0.0 : (double) r2.weight / (double) total;
      lines.add(
          new Line(
              "legacy_" + rarity + "_" + index++,
              "item",
              r2.item,
              rarity,
              eligible ? chance * selection : 0.0,
              chance,
              selection,
              r2.minimum,
              r2.maximum,
              eligible,
              minimumContribution,
              0));
    }
  }

  private static Result result(
      String difficulty,
      double multiplier,
      List<Double> top,
      List<Line> lines,
      boolean exclusive,
      int rolls,
      boolean enabled,
      String basis) {
    TreeMap<String, Double> types = new TreeMap<String, Double>();
    TreeMap<String, Double> rarities = new TreeMap<String, Double>();
    double none = 1.0;
    for (Line l : lines) {
      RaidRewardOdds.merge(types, RaidRewardOdds.typeKey(l.type, l.reference), l.chance, exclusive);
      RaidRewardOdds.merge(rarities, l.rarity, l.chance, exclusive);
      none = exclusive ? none - l.chance : none * (1.0 - l.chance);
    }
    return new Result(
        difficulty,
        multiplier,
        List.copyOf(top),
        List.copyOf(lines),
        Collections.unmodifiableMap(types),
        Collections.unmodifiableMap(rarities),
        Math.clamp(none, 0.0, 1.0),
        rolls,
        enabled,
        basis);
  }

  private static void merge(
      Map<String, Double> values, String key, double chance, boolean exclusive) {
    values.merge(
        key,
        chance,
        (a, b) -> Math.clamp(exclusive ? a + b : 1.0 - (1.0 - a) * (1.0 - b), 0.0, 1.0));
  }

  static String typeKey(String type, String reference) {
    return type.equals("currency") ? reference : type;
  }

  static String typeName(String key) {
    return switch (key) {
      case "impactor:dollars" -> "Dollars";
      case "impactor:tokens" -> "Tokens";
      case "currency" -> "Moedas";
      case "fragment" -> "Fragmentos de chave";
      case "title" -> "Títulos";
      case "particle" -> "Partículas";
      case "item" -> "Itens";
      default -> key;
    };
  }

  static String rarityName(String key) {
    return switch (key) {
      case "common" -> "Comum";
      case "rare" -> "Raro";
      case "epic" -> "Épico";
      case "legendary" -> "Lendário";
      case "legacy" -> "Itens tradicionais";
      case "0" -> "Padrão (raridade 0)";
      default -> key.matches("[0-9]+") ? "Raridade " + key : key;
    };
  }

  static String percent(double value) {
    if (value > 0.0 && value < 1.0E-4) {
      return "<0,01%";
    }
    return BigDecimal.valueOf(Math.clamp(value, 0.0, 1.0) * 100.0)
            .setScale(2, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
            .replace('.', ',')
        + "%";
  }

  static enum Scope {
    GENERAL,
    SPECIAL,
    LEGACY;
  }

  record Result(
      String difficulty,
      double multiplier,
      List<Double> topChances,
      List<Line> lines,
      Map<String, Double> types,
      Map<String, Double> rarities,
      double none,
      int rolls,
      boolean enabled,
      String basis) {}

  record Line(
      String id,
      String type,
      String reference,
      String rarity,
      double chance,
      double configuredChance,
      double selectionChance,
      long minimum,
      long maximum,
      boolean eligible,
      double minimumContribution,
      int maximumRank) {}
}
