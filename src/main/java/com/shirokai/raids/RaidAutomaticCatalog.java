package com.shirokai.raids;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.random.RandomGenerator;

final class RaidAutomaticCatalog {
  static final Set<String> SPECIAL_LABELS =
      Set.of("legendary", "mythical", "ultra_beast", "paradox");

  RaidAutomaticCatalog() {}

  static int slotsUntilSpecial(long starts) {
    if (starts < 0L || starts == Long.MAX_VALUE) {
      throw new IllegalArgumentException("Contador automático inválido");
    }
    return 20 - (int) (starts % 20L);
  }

  static boolean specialDue(long starts) {
    if (starts < 0L || starts == Long.MAX_VALUE) {
      throw new IllegalArgumentException("Contador automático inválido");
    }
    return starts % 20L == 19L;
  }

  static boolean eligible(Species s, RaidCatalogSettings c) {
    return s.implemented
        && s.finalEvolution
        && s.id.matches("[a-z0-9_.-]+:[a-z0-9_.-]+")
        && c.namespaces.contains(s.id.split(":", 2)[0])
        && !c.blocked.contains(s.id)
        && s.total() >= c.minimumBaseStats
        && s.offense() >= c.minimumOffense
        && s.heightMetres >= c.minimumHeightMetres
        && s.heightMetres <= c.maximumHeightMetres
        && s.moves.size() >= 2;
  }

  static String difficulty(Species s) {
    return s.special()
        ? (s.total() >= 660 || s.labels.contains("restricted") ? "supremo" : "lendario")
        : (s.power() >= 590.0 ? "epico" : (s.power() >= 535.0 ? "raro" : "normal"));
  }

  static Draw draw(
      Collection<Species> species,
      RaidCatalogSettings settings,
      long starts,
      List<String> recentNormal,
      List<String> recentSpecial,
      RandomGenerator random) {
    if (starts < 0L || starts == Long.MAX_VALUE) {
      throw new IllegalArgumentException("Contador automático inválido");
    }
    String selectedDifficulty =
        settings.weighted()
            ? RaidAutomaticCatalog.chooseDifficulty(species, settings, random)
            : null;
    boolean special =
        selectedDifficulty == null
            ? RaidAutomaticCatalog.specialDue(starts)
            : Set.of("lendario", "supremo").contains(selectedDifficulty);
    List<Species> pool =
        species.stream()
            .filter(
                s ->
                    RaidAutomaticCatalog.eligible(s, settings)
                        && (selectedDifficulty == null
                            ? s.special() == special
                            : RaidAutomaticCatalog.difficulty(s).equals(selectedDifficulty)))
            .sorted(Comparator.comparing(Species::id))
            .toList();
    if (pool.isEmpty()) {
      throw new IllegalStateException(
          special
              ? "20ª raid aguarda um lendário/especial elegível no catálogo; nenhuma raid comum foi"
                    + " substituída."
              : "Nenhum Pokémon final e forte disponível com os filtros do catálogo.");
    }
    List<String> history = special ? recentSpecial : recentNormal;
    int limit = special ? settings.recentSpecial : settings.recentNormal;
    List<String> recent = history.subList(Math.max(0, history.size() - limit), history.size());
    List<Species> fresh = pool.stream().filter(s -> !recent.contains(s.id)).toList();
    List<Species> choices = fresh.isEmpty() ? pool : fresh;
    Species chosen = choices.get(random.nextInt(choices.size()));
    String difficulty = RaidAutomaticCatalog.difficulty(chosen);
    RaidCatalogSettings.Profile profile = settings.profiles.get(difficulty);
    RaidConfig.Boss boss = new RaidConfig.Boss();
    boss.id =
        "auto_" + chosen.id.substring(chosen.id.indexOf(58) + 1).replaceAll("[^a-z0-9_-]", "_");
    boss.species = chosen.id;
    boss.difficulty = difficulty;
    String string = chosen.name;
    boss.name =
        string
            + " — Raid "
            + (switch (difficulty) {
              case "raro" -> "Rara";
              case "epico" -> "Épica";
              case "lendario" -> "Lendária";
              case "supremo" -> "Suprema";
              default -> "Normal";
            });
    boss.level = profile.level;
    boss.iv = profile.iv;
    boss.offenseEv = profile.offenseEv;
    boss.speedEv = profile.speedEv;
    boss.healthEv = profile.healthEv;
    boss.strongPhysical = chosen.attack >= chosen.specialAttack;
    boss.competitiveNature = true;
    boss.moves = List.copyOf(chosen.moves);
    boss.rewards = profile.rewards;
    double strength = Math.clamp(chosen.power() / profile.referencePower, 0.85, 1.15);
    boss.hp =
        Math.round(
            (double)
                    ((long) settings.expectedPlayers
                        * (long) settings.estimatedDamagePerTurn
                        * (long) profile.targetTurns)
                * strength);
    boss.damageMultiplier = profile.damageMultiplier;
    boss.scale = (float) Math.clamp(profile.targetHeightMetres / chosen.heightMetres, 0.75, 3.0);
    boss.shiny = random.nextDouble() < settings.shinyChance;
    boss.validate();
    return new Draw(chosen, boss, special);
  }

  static String chooseDifficulty(
      Collection<Species> species, RaidCatalogSettings settings, RandomGenerator random) {
    HashSet<String> available = new HashSet<String>();
    for (Species s : species) {
      if (!RaidAutomaticCatalog.eligible(s, settings)) continue;
      available.add(RaidAutomaticCatalog.difficulty(s));
    }
    double total = 0.0;
    for (String id : RaidCatalogSettings.ORDER) {
      if (!available.contains(id)) continue;
      total += settings.difficultyWeights.get(id).doubleValue();
    }
    if (total <= 0.0) {
      throw new IllegalStateException(
          "Nenhuma espécie elegível nas dificuldades com chance positiva.");
    }
    double roll = random.nextDouble() * total;
    String last = null;
    for (String id : RaidCatalogSettings.ORDER) {
      double weight = settings.difficultyWeights.get(id);
      if (!available.contains(id) || weight <= 0.0) continue;
      last = id;
      if (roll < weight) {
        return id;
      }
      roll -= weight;
    }
    return Objects.requireNonNull(last);
  }

  static void record(RaidState state, Draw draw, RaidCatalogSettings settings) {
    if (state.automaticRaidStarts == Long.MAX_VALUE) {
      throw new IllegalStateException("Contador automático esgotado");
    }
    ++state.automaticRaidStarts;
    List<String> history = draw.special ? state.catalogRecentSpecial : state.catalogRecentNormal;
    int limit = draw.special ? settings.recentSpecial : settings.recentNormal;
    history.remove(draw.species.id);
    history.add(draw.species.id);
    while (history.size() > limit) {
      history.removeFirst();
    }
  }

  record Species(
      String id,
      String name,
      boolean implemented,
      boolean finalEvolution,
      int hp,
      int attack,
      int defence,
      int specialAttack,
      int specialDefence,
      int speed,
      double heightMetres,
      Set<String> labels,
      List<String> moves) {
    int total() {
      return this.hp
          + this.attack
          + this.defence
          + this.specialAttack
          + this.specialDefence
          + this.speed;
    }

    int offense() {
      return Math.max(this.attack, this.specialAttack);
    }

    boolean special() {
      return this.labels.stream().anyMatch(SPECIAL_LABELS::contains);
    }

    double power() {
      return (double) this.total()
          + (double) (this.offense() - 100) * 0.75
          + (double) (this.speed - 80) * 0.6
          + (double) (this.hp + this.defence + this.specialDefence - 240) * 0.15;
    }
  }

  record Draw(Species species, RaidConfig.Boss boss, boolean special) {}
}
