package com.shirokai.raids;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

public final class RaidRewardSettings {
  public static final Set<String> DIFFICULTIES =
      Set.of("normal", "raro", "epico", "lendario", "supremo");
  public Pools general = new Pools();
  public Pools special = new Pools();
  public Difficulties difficulties = new Difficulties();
  public Top3 top3 = new Top3();
  public Bosses bosses = new Bosses();
  public Duplicates duplicates = new Duplicates();
  public Integrations integrations = new Integrations();
  public RaidEventPlan event;

  static RaidRewardSettings defaults() {
    RaidRewardSettings c = new RaidRewardSettings();
    String[] ids = new String[] {"normal", "raro", "epico", "lendario", "supremo"};
    String[] crates = new String[] {"shiny1", "shiny1", "mega", "lendaria", "shiny2"};
    for (int i = 0; i < ids.length; ++i) {
      String id = ids[i];
      c.difficulties.values.put(id, new Difficulty(id, 1.0 + (double) i * 0.5));
      c.top3.chances.put(
          id,
          List.of(
              Double.valueOf(0.3 + (double) i * 0.03),
              Double.valueOf(0.18 + (double) i * 0.02),
              Double.valueOf(0.08 + (double) i * 0.01)));
      Reward dollars = new Reward(id + "_dollars", "currency", "impactor:dollars", 200L, 400L);
      Reward tokens = new Reward(id + "_tokens", "currency", "impactor:tokens", 1L, 3L);
      Reward fragments = new Reward(id + "_fragment", "fragment", crates[i], 1L, 2L);
      fragments.chance = 0.35;
      c.general.pools.put(id, List.of(dollars, tokens, fragments));
      Reward specialDollars =
          new Reward(id + "_bonus_dollars", "currency", "impactor:dollars", 1000L, 2000L);
      Reward specialTokens =
          new Reward(id + "_bonus_tokens", "currency", "impactor:tokens", 5L, 10L);
      Reward specialFragment = new Reward(id + "_bonus_fragment", "fragment", crates[i], 2L, 4L);
      c.special.pools.put(id, List.of(specialDollars, specialTokens, specialFragment));
    }
    return c;
  }

  static RaidRewardSettings load(Path directory) throws IOException {
    RaidRewardSettings d = RaidRewardSettings.defaults();
    RaidRewardSettings c = new RaidRewardSettings();
    c.general = RaidRewardSettings.load(directory, "general.json", d.general, Pools.class);
    c.special = RaidRewardSettings.load(directory, "special.json", d.special, Pools.class);
    c.difficulties =
        RaidRewardSettings.load(directory, "difficulties.json", d.difficulties, Difficulties.class);
    c.top3 = RaidRewardSettings.load(directory, "top3.json", d.top3, Top3.class);
    c.bosses = RaidRewardSettings.load(directory, "bosses.json", d.bosses, Bosses.class);
    c.duplicates =
        RaidRewardSettings.load(directory, "duplicates.json", d.duplicates, Duplicates.class);
    c.integrations =
        RaidRewardSettings.load(directory, "integrations.json", d.integrations, Integrations.class);
    c.validate();
    return c;
  }

  private static <T> T load(Path dir, String file, T defaults, Class<T> type) throws IOException {
    JsonFiles.defaultFile(dir.resolve(file), defaults);
    return JsonFiles.read(dir.resolve(file), type);
  }

  void validate() {
    Object v;
    HeldItemPolicy.validate(this.integrations);
    RaidRewardSettings.require(
        this.general != null
            && this.special != null
            && this.difficulties != null
            && this.top3 != null
            && this.bosses != null
            && this.duplicates != null
            && this.integrations != null,
        "Configuração modular ausente");
    HashSet<String> ids = new HashSet<String>();
    RaidRewardSettings.validatePools(this.general, ids);
    RaidRewardSettings.validatePools(this.special, ids);
    RaidRewardSettings.require(
        this.difficulties.values != null
            && this.difficulties.values.keySet().equals(DIFFICULTIES)
            && this.top3.chances != null
            && this.top3.chances.keySet().equals(DIFFICULTIES),
        "Configure as cinco dificuldades");
    for (Map.Entry<String, Difficulty> entry : this.difficulties.values.entrySet()) {
      v = entry.getValue();
      RaidRewardSettings.require(
          v != null
              && this.general.pools.containsKey(((Difficulty) v).general)
              && this.special.pools.containsKey(((Difficulty) v).special)
              && RaidRewardSettings.finite(((Difficulty) v).quantityMultiplier, 0.01, 100.0),
          "Dificuldade inválida");
      List<Double> list = this.top3.chances.get(entry.getKey());
      RaidRewardSettings.require(
          list != null
              && list.size() == 3
              && list.stream().allMatch(p -> p != null && RaidRewardSettings.probability(p))
              && list.get(0) >= list.get(1)
              && list.get(1) >= list.get(2)
              && (list.get(0) == 0.0 || list.get(0) > list.get(1))
              && (list.get(1) == 0.0 || list.get(1) > list.get(2)),
          "Chances TOP 3 inválidas");
    }
    RaidRewardSettings.require(
        this.bosses.values != null && this.bosses.values.size() <= 1000, "Overrides inválidos");
    for (Map.Entry<String, Override> entry : this.bosses.values.entrySet()) {
      v = (Override) entry.getValue();
      RaidRewardSettings.require(
          !(!entry.getKey().matches("[a-z0-9_-]+")
              || v == null
              || ((Override) v).difficulty != null
                  && !DIFFICULTIES.contains(((Override) v).difficulty)
              || ((Override) v).general != null
                  && !this.general.pools.containsKey(((Override) v).general)
              || ((Override) v).special != null
                  && !this.special.pools.containsKey(((Override) v).special)
              || !RaidRewardSettings.finite(((Override) v).quantityMultiplier, 0.01, 100.0)),
          "Override inválido");
    }
    for (Policy iterator : new Policy[] {this.duplicates.titles, this.duplicates.particles}) {
      RaidRewardSettings.require(
          iterator != null
              && ((Policy) ((Object) iterator)).policy != null
              && ((Policy) ((Object) iterator)).maximumAttempts >= 1
              && ((Policy) ((Object) iterator)).maximumAttempts <= 64,
          "Política de duplicata inválida");
      if (((Policy) ((Object) iterator)).compensation == null) continue;
      ((Policy) ((Object) iterator)).compensation.validate();
      RaidRewardSettings.require(
          Set.of("currency", "fragment").contains(((Policy) ((Object) iterator)).compensation.type),
          "Compensação deve ser moeda ou fragmento");
    }
    for (Difficulty difficulty : this.difficulties.values.values()) {
      RaidRewardSettings.require(
          this.general.pools.get(difficulty.general).size()
                  + (this.special.pools.get(difficulty.special).isEmpty() ? 0 : 1)
              <= this.integrations.maximumRewardsPerPlayer,
          "Pool excede limite por jogador");
    }
    for (Override override : this.bosses.values.values()) {
      for (Difficulty difficulty : this.difficulties.values.values()) {
        RaidRewardSettings.require(
            this.general
                        .pools
                        .get(override.general == null ? difficulty.general : override.general)
                        .size()
                    + (this.special
                            .pools
                            .get(override.special == null ? difficulty.special : override.special)
                            .isEmpty()
                        ? 0
                        : 1)
                <= this.integrations.maximumRewardsPerPlayer,
            "Override excede limite por jogador");
      }
    }
    Integrations i = this.integrations;
    RaidRewardSettings.require(
        RaidRewardSettings.probability(i.minimumContribution)
            && i.deliveriesPerTick >= 1
            && i.deliveriesPerTick <= 100
            && i.maximumRewardsPerPlayer >= 1
            && i.maximumRewardsPerPlayer <= 128
            && i.maximumPending >= 128
            && i.maximumPending <= 1000000
            && i.maximumAmount >= 1L
            && i.maximumAmount <= 1000000000L,
        "Limites de distribuição inválidos");
  }

  private static void validatePools(Pools pools, Set<String> ids) {
    RaidRewardSettings.require(
        pools.pools != null && !pools.pools.isEmpty() && pools.pools.size() <= 100,
        "Pools inválidos");
    for (Map.Entry<String, List<Reward>> e : pools.pools.entrySet()) {
      RaidRewardSettings.require(
          e.getKey().matches("[a-z0-9_-]+") && e.getValue() != null && e.getValue().size() <= 64,
          "Pool inválido");
      for (Reward r : e.getValue()) {
        RaidRewardSettings.require(r != null, "Recompensa ausente");
        r.validate();
        RaidRewardSettings.require(ids.add(r.id), "ID de recompensa duplicado: " + r.id);
      }
    }
  }

  static boolean probability(double n) {
    return RaidRewardSettings.finite(n, 0.0, 1.0);
  }

  static boolean finite(double n, double min, double max) {
    return Double.isFinite(n) && n >= min && n <= max;
  }

  static void require(boolean value, String error) {
    if (!value) {
      throw new IllegalArgumentException(error);
    }
  }

  static BigDecimal scopedAmount(
      String scope,
      Reward reward,
      double contribution,
      double multiplier,
      long cap,
      RandomGenerator random) {
    if (scope.equals("general") && reward.type.equals("currency")) {
      return RaidRewardSettings.scopedScaledAmount(
          scope, reward, reward.minimum, contribution, multiplier, cap);
    }
    return RaidRewardSettings.amount(reward, contribution, multiplier, cap, random);
  }

  static BigDecimal scopedScaledAmount(
      String scope, Reward reward, long base, double contribution, double multiplier, long cap) {
    if (scope.equals("general") && reward.type.equals("currency")) {
      BigDecimal amount =
          BigDecimal.valueOf(reward.minimum)
              .add(
                  BigDecimal.valueOf(reward.maximum - reward.minimum)
                      .multiply(BigDecimal.valueOf(Math.clamp(contribution, 0.0, 1.0))));
      return BigDecimal.valueOf(Math.max(1L, Math.min(cap, amount.longValue())));
    }
    return RaidRewardSettings.scaledAmount(reward, base, contribution, multiplier, cap);
  }

  static BigDecimal amount(
      Reward reward, double contribution, double multiplier, long cap, RandomGenerator random) {
    if (reward.cosmetic()) {
      return BigDecimal.ONE;
    }
    long base = random.nextLong(reward.minimum, reward.maximum + 1L);
    return RaidRewardSettings.scaledAmount(reward, base, contribution, multiplier, cap);
  }

  static BigDecimal scaledAmount(
      Reward reward, long base, double contribution, double multiplier, long cap) {
    if (reward.cosmetic()) {
      return BigDecimal.ONE;
    }
    double n =
        (double) base
            * (reward.baseMultiplier + contribution * reward.damageMultiplier)
            * multiplier;
    return BigDecimal.valueOf(
        Math.max(
            1L,
            Math.min(
                reward.type.equals("fragment") ? Math.min(64L, cap) : cap, (long) Math.floor(n))));
  }

  public static final class Pools {
    public Map<String, List<Reward>> pools = new TreeMap<String, List<Reward>>();
  }

  public static final class Difficulties {
    public Map<String, Difficulty> values = new TreeMap<String, Difficulty>();
  }

  public static final class Top3 {
    public Map<String, List<Double>> chances = new TreeMap<String, List<Double>>();
  }

  public static final class Bosses {
    public Map<String, Override> values = new TreeMap<String, Override>();
  }

  public static final class Duplicates {
    public Policy titles = Duplicates.defaultPolicy();
    public Policy particles = Duplicates.defaultPolicy();

    private static Policy defaultPolicy() {
      Policy p = new Policy();
      p.compensation = new Reward("duplicate_compensation", "currency", "impactor:tokens", 2L, 2L);
      return p;
    }
  }

  public static final class Integrations {
    public boolean enabled = true;
    public boolean legacyItems = true;
    public boolean impactor = true;
    public boolean crates = true;
    public int heldItemCooldownRaids = 1;
    public Set<String> heldItems = HeldItemPolicy.defaults();
    public double minimumContribution = 0.01;
    public int deliveriesPerTick = 4;
    public int maximumRewardsPerPlayer = 32;
    public int maximumPending = 100000;
    public long maximumAmount = 1000000L;
  }

  public static final class Difficulty {
    public String general = "normal";
    public String special = "normal";
    public double quantityMultiplier = 1.0;

    public Difficulty() {}

    Difficulty(String id, double multiplier) {
      this.general = id;
      this.special = id;
      this.quantityMultiplier = multiplier;
    }
  }

  public static final class Reward {
    public String id;
    public String type = "currency";
    public String reference = "impactor:dollars";
    public long minimum = 1L;
    public long maximum = 1L;
    public double chance = 1.0;
    public double minimumContribution = 0.0;
    public double baseMultiplier = 0.25;
    public double damageMultiplier = 3.0;
    public int weight = 1;
    public int rarity = 0;
    public int maximumRank = 0;

    public Reward() {}

    public Reward(String id, String type, String reference, long min, long max) {
      this.id = id;
      this.type = type;
      this.reference = reference;
      this.minimum = min;
      this.maximum = max;
    }

    public boolean cosmetic() {
      return this.type.equals("title") || this.type.equals("particle");
    }

    public void validate() {
      RaidRewardSettings.require(
          this.id != null
              && this.id.matches("[a-z0-9_.-]+")
              && this.type != null
              && this.type.matches("[a-z0-9_.-]+")
              && this.reference != null
              && !this.reference.isBlank()
              && this.reference.length() <= 128,
          "Identificador de recompensa inválido");
      RaidRewardSettings.require(
          this.minimum >= 1L
              && this.maximum >= this.minimum
              && this.maximum <= 1000000000L
              && this.weight >= 1
              && this.weight <= 100000
              && this.rarity >= 0
              && this.rarity <= 10
              && this.maximumRank >= 0
              && this.maximumRank <= 100,
          "Quantidade/raridade inválida: " + this.id);
      RaidRewardSettings.require(
          RaidRewardSettings.probability(this.chance)
              && RaidRewardSettings.probability(this.minimumContribution)
              && RaidRewardSettings.finite(this.baseMultiplier, 0.0, 100.0)
              && RaidRewardSettings.finite(this.damageMultiplier, 0.0, 100.0),
          "Probabilidade/multiplicador inválido: " + this.id);
      RaidRewardSettings.require(
          !this.cosmetic() || this.minimum == 1L && this.maximum == 1L,
          "Cosmético deve ter quantidade 1");
      if (this.type.equals("currency")) {
        RaidRewardSettings.require(
            Set.of("impactor:dollars", "impactor:tokens").contains(this.reference),
            "Moeda não permitida");
      }
    }
  }

  public static final class Override {
    public String difficulty;
    public String general;
    public String special;
    public double quantityMultiplier = 1.0;
  }

  public static final class Policy {
    public Duplicate policy = Duplicate.COMPENSATE;
    public int maximumAttempts = 8;
    public Reward compensation;
  }

  public static enum Duplicate {
    REROLL,
    COMPENSATE,
    SKIP;
  }
}
