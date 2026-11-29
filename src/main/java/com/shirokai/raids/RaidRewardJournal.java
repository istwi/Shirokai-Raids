package com.shirokai.raids;

import com.shirokai.raids.core.RaidDamageTracker;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

final class RaidRewardJournal {
  static final int MAX_PHYSICAL_REWARDS = 2;
  private final Data data;
  private final Runnable persist;
  private final Executor executor;
  private final Consumer<String> audit;
  private final Map<String, RaidRewardHandler> handlers = new HashMap<String, RaidRewardHandler>();
  private final Set<String> busy = new HashSet<String>();
  private final LongSupplier clock;
  private Predicate<UUID> online = id -> true;
  private final Map<String, Retry> retryPlayers = new HashMap<String, Retry>();
  private final Set<String> warned = new HashSet<String>();
  private static final long[] RETRY_DELAYS = new long[] {10000L, 30000L, 60000L};
  private boolean manual;
  private final Set<String> requested = new HashSet<String>();
  private int receiptCursor;
  private final Map<String, Long> receiptChecks = new HashMap<String, Long>();
  private boolean failed;
  private int cursor;
  private Consumer<Grant> delivered = grant -> {};
  private Consumer<Grant> reconciled = grant -> {};
  private Consumer<Grant> confirmed = grant -> {};

  void online(Predicate<UUID> predicate) {
    this.online = Objects.requireNonNull(predicate);
  }

  void wake(UUID player) {
    this.retryPlayers.remove(player.toString());
  }

  private boolean waiting(Grant g) {
    Retry retry = this.retryPlayers.get(g.player);
    return retry != null && this.clock.getAsLong() < retry.until;
  }

  private void defer(Grant g) {
    Retry old;
    if (this.manual) {
      this.cancel(UUID.fromString(g.player));
    }
    int failures =
        (old = this.retryPlayers.get(g.player)) == null
            ? 1
            : Math.min(RETRY_DELAYS.length, old.failures + 1);
    this.retryPlayers.put(
        g.player, new Retry(failures, this.clock.getAsLong() + RETRY_DELAYS[failures - 1]));
  }

  private void warnOnce(Grant g, String reason) {
    if (this.warned.add(g.id)) {
      this.audit.accept(
          "Consulta de recompensa adiada: "
              + g.id
              + " "
              + reason
              + "; nova tentativa com intervalo");
    }
  }

  private boolean prepared(Grant g, RaidRewardHandler handler) {
    if (!this.online.test(UUID.fromString(g.player))) {
      if (this.manual) {
        this.cancel(UUID.fromString(g.player));
      }
      return false;
    }
    try {
      if (!handler.ready(
          UUID.fromString(g.player), g.id, g.choice.reward.reference, g.choice.amount)) {
        this.defer(g);
        return false;
      }
      return true;
    } catch (LinkageError | RuntimeException error) {
      this.defer(g);
      this.warnOnce(g, error.toString());
      return false;
    }
  }

  void manual(boolean enabled) {
    this.manual = enabled;
    if (enabled) {
      this.requested.clear();
    }
  }

  void cancel(UUID player) {
    String owner = player.toString();
    this.requested.removeIf(
        id -> {
          Grant grant = this.data.grants.get(id);
          return grant == null || grant.player.equals(owner);
        });
  }

  boolean requestOne(UUID player, String transaction) {
    Grant grant = this.data.grants.get(transaction);
    if (grant == null
        || !grant.player.equals(player.toString())
        || grant.status != Status.PENDING
        || this.busy.contains(transaction)) {
      return false;
    }
    this.requested.add(transaction);
    this.wake(player);
    this.tick(1, player.toString());
    return true;
  }

  boolean hasReceipt(Grant grant) {
    RaidRewardHandler handler = this.handlers.get(grant.choice.reward.type);
    try {
      return handler != null && handler.hasReceipt(UUID.fromString(grant.player), grant.id);
    } catch (LinkageError | RuntimeException ignored) {
      return false;
    }
  }

  void reconcile(UUID player, int budget) {
    this.reconcile(Set.of(player), budget);
  }

  void reconcile(Set<UUID> players, int budget) {
    if (this.failed || budget < 1 || players.isEmpty()) {
      return;
    }
    HashSet<String> owners = new HashSet<String>();
    for (UUID player : players) {
      owners.add(player.toString());
    }
    int started = 0;
    long now = this.clock.getAsLong();
    List<Grant> snapshot = List.copyOf(this.data.grants.values());
    if (snapshot.isEmpty()) {
      return;
    }
    int start = Math.floorMod(this.receiptCursor, snapshot.size());
    for (int offset = 0; offset < snapshot.size() && started < budget; ++offset) {
      CompletionStage<Boolean> proof;
      RaidRewardHandler handler;
      Long next;
      int index = (start + offset) % snapshot.size();
      this.receiptCursor = (index + 1) % snapshot.size();
      Grant grant = snapshot.get(index);
      if (!owners.contains(grant.player)
          || !this.online.test(UUID.fromString(grant.player))
          || this.busy.contains(grant.id)
          || grant.status != Status.UNCERTAIN
              && (grant.status != Status.PENDING || !this.hasReceipt(grant))
          || (next = this.receiptChecks.get(grant.id)) != null && now < next
          || (handler = this.handlers.get(grant.choice.reward.type)) == null) continue;
      this.receiptChecks.put(grant.id, now + 60000L);
      this.busy.add(grant.id);
      ++started;
      try {
        proof = handler.confirmReceipt(UUID.fromString(grant.player), grant.id);
      } catch (LinkageError | RuntimeException error2) {
        proof = CompletableFuture.failedFuture(error2);
      }
      if (proof == null) {
        proof = CompletableFuture.completedFuture(false);
      }
      proof.whenCompleteAsync(
          (confirmed, error) -> {
            try {
              if (error != null) {
                this.warnOnce(grant, "Recibo ainda não confirmado: " + String.valueOf(error));
                return;
              }
              if (!Boolean.TRUE.equals(confirmed)
                  || this.failed
                  || grant.status != Status.UNCERTAIN && grant.status != Status.PENDING) {
                return;
              }
              this.commit(
                  grant,
                  Status.DONE,
                  "Recibo persistido confirmado; finalização sem reenviar recompensa");
              this.requested.remove(grant.id);
              this.receiptChecks.remove(grant.id);
              this.warned.remove(grant.id);
              try {
                this.reconciled.accept(grant);
              } catch (RuntimeException notification) {
                this.audit.accept("Confirmação salva; aviso visual não enviado: " + grant.id);
              }
            } catch (RuntimeException failure) {
              this.failed = true;
              this.audit.accept(
                  "Confirmação de recibo suspensa; reserva preservada: " + String.valueOf(failure));
            } finally {
              this.busy.remove(grant.id);
            }
          },
          this.executor);
    }
  }

  private void commit(Grant grant, Status status, String event) {
    Status previous = grant.status;
    Set<String> unlocks = this.data.unlocks.get(grant.player);
    HashSet<String> previousUnlocks = unlocks == null ? null : new HashSet<String>(unlocks);
    int auditSize = grant.audit.size();
    grant.status = status;
    if (status == Status.DONE && grant.choice.reward.cosmetic()) {
      this.data
          .unlocks
          .computeIfAbsent(grant.player, k -> new HashSet())
          .add(grant.choice.reward.type + ":" + grant.choice.reward.reference);
    }
    if (event != null && grant.audit.size() < 100) {
      grant.audit.add(event);
    }
    try {
      this.save();
    } catch (RuntimeException failure) {
      Status status2 = grant.status = previous == Status.IN_FLIGHT ? Status.UNCERTAIN : previous;
      if (previousUnlocks == null) {
        this.data.unlocks.remove(grant.player);
      } else {
        this.data.unlocks.put(grant.player, previousUnlocks);
      }
      while (grant.audit.size() > auditSize) {
        grant.audit.remove(grant.audit.size() - 1);
      }
      throw failure;
    }
    if (event != null) {
      this.audit.accept(
          "[rewards] transaction="
              + grant.id
              + " raid="
              + grant.raid
              + " player="
              + grant.player
              + " scope="
              + grant.scope
              + " "
              + event);
    }
  }

  void onConfirmed(Consumer<Grant> listener) {
    this.confirmed = listener;
  }

  void onReconciled(Consumer<Grant> listener) {
    this.reconciled = listener;
  }

  void onDelivered(Consumer<Grant> listener) {
    this.delivered = listener;
  }

  RaidRewardJournal(Data data, Runnable persist, Executor executor, Consumer<String> audit) {
    this(data, persist, executor, audit, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
  }

  RaidRewardJournal(
      Data data, Runnable persist, Executor executor, Consumer<String> audit, LongSupplier clock) {
    this.data = data;
    this.persist = persist;
    this.executor = executor;
    this.audit = audit;
    this.clock = clock;
  }

  void register(String type, RaidRewardHandler handler) {
    if (type == null || handler == null || this.handlers.putIfAbsent(type, handler) != null) {
      throw new IllegalArgumentException("Handler duplicado: " + type);
    }
  }

  Map<String, RaidRewardHandler> handlers() {
    return Map.copyOf(this.handlers);
  }

  void recover() {
    boolean changed = false;
    for (Grant g : this.data.grants.values()) {
      if (g.status != Status.IN_FLIGHT) continue;
      changed = true;
      RaidRewardHandler handler = this.handlers.get(g.choice.reward.type);
      g.status = handler != null && handler.retrySafe() ? Status.PENDING : Status.UNCERTAIN;
      this.log(
          g,
          "Recuperação: "
              + String.valueOf((Object) g.status)
              + "; efeito externo sem recibo não é repetido");
    }
    if (changed) {
      this.save();
    }
  }

  static boolean hasCapacity(
      long pending, int participants, RaidRewardSettings.Integrations limits) {
    return !limits.enabled
        || pending + (long) participants * (long) limits.maximumRewardsPerPlayer
            <= (long) limits.maximumPending;
  }

  static boolean eligible(RaidRewardSettings.Reward reward, double contribution, int rank) {
    return contribution >= reward.minimumContribution
        && (reward.maximumRank == 0 || rank <= reward.maximumRank);
  }

  void award(
      String raid,
      String boss,
      String difficulty,
      long maxHp,
      List<RaidDamageTracker.Entry> ranking,
      RaidRewardSettings settings,
      RandomGenerator random) {
    if (!settings.integrations.enabled || this.data.raids.contains(raid)) {
      return;
    }
    HeldItemPolicy.validate(settings.integrations);
    HashMap<String, List<Set<String>>> historyChanges = new HashMap<String, List<Set<String>>>();
    RaidRewardSettings.Override override = settings.bosses.values.get(boss);
    String category =
        override != null && override.difficulty != null ? override.difficulty : difficulty;
    RaidRewardSettings.Difficulty d = settings.difficulties.values.get(category);
    if (d == null) {
      throw new IllegalArgumentException("Dificuldade desconhecida: " + category);
    }
    List<RaidRewardSettings.Reward> general =
        settings.general.pools.get(
            override != null && override.general != null ? override.general : d.general);
    List<RaidRewardSettings.Reward> special =
        settings.special.pools.get(
            override != null && override.special != null ? override.special : d.special);
    double multiplier =
        d.quantityMultiplier * (override == null ? 1.0 : override.quantityMultiplier);
    ArrayList<Grant> generated = new ArrayList<Grant>();
    int rank = 0;
    List<RaidDamageTracker.Entry> ordered =
        ranking.stream()
            .sorted(
                Comparator.comparingLong(RaidDamageTracker.Entry::damage)
                    .reversed()
                    .thenComparing(e -> e.player().toString()))
            .toList();
    for (RaidDamageTracker.Entry entry : ordered) {
      ++rank;
      double contribution =
          maxHp > 0L ? Math.min(1.0, (double) entry.damage() / (double) maxHp) : 0.0;
      if (contribution <= 0.0 || contribution < settings.integrations.minimumContribution) continue;
      List<Set<String>> history =
          this.data.heldHistory.getOrDefault(entry.player().toString(), List.of());
      Set<String> blocked =
          HeldItemPolicy.blocked(history, settings.integrations.heldItemCooldownRaids);
      HashSet<String> selectedHeld = new HashSet<String>();
      int perPlayer = 0;
      int physical = 0;
      for (RaidRewardSettings.Reward reward : general) {
        Grant prize;
        if (!RaidRewardJournal.eligible(reward, contribution, rank)
            || HeldItemPolicy.held(reward, settings.integrations)
                && (blocked.contains(reward.reference) || selectedHeld.contains(reward.reference))
            || !(random.nextDouble()
                < RaidEventRewards.chance(reward, reward.chance, settings.event))
            || RaidRewardJournal.usesPhysicalSlot(
                    prize =
                        RaidRewardJournal.grant(
                            raid,
                            entry.player(),
                            "general",
                            category,
                            rank,
                            contribution,
                            reward,
                            general,
                            multiplier,
                            settings,
                            random))
                && physical++ >= 2) continue;
        if (++perPlayer > settings.integrations.maximumRewardsPerPlayer) {
          throw new IllegalArgumentException("Prêmios por jogador excedem limite");
        }
        generated.add(prize);
        if (!HeldItemPolicy.held(reward, settings.integrations)) continue;
        selectedHeld.add(reward.reference);
      }
      if (rank <= 3) {
        boolean eventRoll = settings.event != null && settings.event.drop != 1.0;
        double topChance = settings.top3.chances.get(category).get(rank - 1);
        if (eventRoll || random.nextDouble() < topChance) {
          int place = rank;
          double share = contribution;
          List<RaidRewardSettings.Reward> candidates =
              special.stream()
                  .filter(r -> RaidRewardJournal.eligible(r, share, place))
                  .filter(
                      r ->
                          !HeldItemPolicy.held(r, settings.integrations)
                              || !blocked.contains(r.reference)
                                  && !selectedHeld.contains(r.reference))
                  .toList();
          if (!candidates.isEmpty()) {
            Grant prize;
            double chance;
            RaidRewardSettings.Reward reward = RaidRewardJournal.select(candidates, random);
            double d2 =
                chance =
                    eventRoll
                        ? RaidEventRewards.chance(reward, topChance * reward.chance, settings.event)
                        : reward.chance;
            if (random.nextDouble() < chance
                && (!RaidRewardJournal.usesPhysicalSlot(
                        prize =
                            RaidRewardJournal.grant(
                                raid,
                                entry.player(),
                                "special",
                                category,
                                rank,
                                contribution,
                                reward,
                                special,
                                multiplier,
                                settings,
                                random))
                    || physical < 2)) {
              if (++perPlayer > settings.integrations.maximumRewardsPerPlayer) {
                throw new IllegalArgumentException("Prêmios por jogador excedem limite");
              }
              generated.add(prize);
              if (HeldItemPolicy.held(reward, settings.integrations)) {
                selectedHeld.add(reward.reference);
              }
            }
          }
        }
      }
      historyChanges.put(
          entry.player().toString(),
          HeldItemPolicy.advance(
              history, selectedHeld, settings.integrations.heldItemCooldownRaids));
    }
    long outstanding =
        this.data.grants.values().stream()
            .filter(g -> g.status != Status.DONE && g.status != Status.SKIPPED)
            .count();
    if (outstanding + (long) generated.size() > (long) settings.integrations.maximumPending) {
      throw new IllegalStateException("Limite de recompensas pendentes atingido");
    }
    for (Grant g2 : generated) {
      this.data.grants.put(g2.id, g2);
      this.log(
          g2,
          "Sorteio: "
              + g2.choice.reward.id
              + " x"
              + String.valueOf(g2.choice.amount)
              + " posição="
              + g2.rank
              + " contribuição="
              + g2.contribution);
    }
    this.data.heldHistory.putAll(historyChanges);
    for (String owner : historyChanges.keySet()) {
      this.data.heldHistoryRaid.put(owner, raid);
    }
    this.data.raids.add(raid);
  }

  private static Grant grant(
      String raid,
      UUID player,
      String scope,
      String difficulty,
      int rank,
      double contribution,
      RaidRewardSettings.Reward r,
      List<RaidRewardSettings.Reward> pool,
      double multiplier,
      RaidRewardSettings settings,
      RandomGenerator random) {
    Grant g = new Grant();
    g.event = settings.event == null ? null : JsonFiles.copy(settings.event, RaidEventPlan.class);
    g.eventCap = settings.integrations.maximumAmount;
    g.raid = raid;
    g.player = player.toString();
    g.scope = scope;
    g.difficulty = difficulty;
    g.rank = rank;
    g.contribution = contribution;
    g.originalReward = r.id;
    g.id =
        UUID.nameUUIDFromBytes(
                (raid + ":" + String.valueOf(player) + ":" + scope + ":" + r.id)
                    .getBytes(StandardCharsets.UTF_8))
            .toString();
    g.choice =
        new Choice(
            r,
            RaidEventRewards.amount(
                r,
                RaidRewardSettings.scopedAmount(
                    scope,
                    r,
                    contribution,
                    multiplier,
                    settings.integrations.maximumAmount,
                    random),
                g.event,
                g.eventCap));
    RaidRewardJournal.reducePhysical(g.choice);
    if (HeldItemPolicy.held(r, settings.integrations)) {
      g.choice.amount = BigDecimal.ONE;
    }
    RaidRewardSettings.Policy policy =
        r.type.equals("title") ? settings.duplicates.titles : settings.duplicates.particles;
    g.policy = JsonFiles.copy(policy, RaidRewardSettings.Policy.class);
    if (g.policy.compensation != null) {
      long cap =
          g.policy.compensation.type.equals("fragment")
              ? Math.min(64L, settings.integrations.maximumAmount)
              : settings.integrations.maximumAmount;
      g.policy.compensation.maximum = Math.min(cap, g.policy.compensation.maximum);
      g.policy.compensation.minimum = Math.min(cap, g.policy.compensation.minimum);
    }
    for (RaidRewardSettings.Reward alternative : pool) {
      if (alternative.rarity > r.rarity
          || !RaidRewardJournal.eligible(alternative, contribution, rank)
          || HeldItemPolicy.held(alternative, settings.integrations)) continue;
      Choice choice =
          new Choice(
              alternative,
              RaidEventRewards.amount(
                  alternative,
                  RaidRewardSettings.scopedAmount(
                      scope,
                      alternative,
                      contribution,
                      multiplier,
                      settings.integrations.maximumAmount,
                      random),
                  g.event,
                  g.eventCap));
      RaidRewardJournal.reducePhysical(choice);
      g.alternatives.add(choice);
    }
    g.resolved = !r.cosmetic();
    return g;
  }

  private static RaidRewardSettings.Reward select(
      List<RaidRewardSettings.Reward> pool, RandomGenerator random) {
    int n = random.nextInt(pool.stream().mapToInt(r -> r.weight).sum());
    for (RaidRewardSettings.Reward r2 : pool) {
      if ((n -= r2.weight) >= 0) continue;
      return r2;
    }
    throw new AssertionError();
  }

  boolean matches(Data source) {
    return this.data == source;
  }

  boolean processing(Grant grant) {
    return this.busy.contains(grant.id) || grant.status == Status.IN_FLIGHT;
  }

  static boolean usesPhysicalSlot(Grant prize) {
    return RaidEventRewards.physical(prize.choice.reward)
        || prize.choice.reward.cosmetic()
            && (prize.policy.compensation != null
                    && RaidEventRewards.physical(prize.policy.compensation)
                || prize.alternatives.stream()
                    .anyMatch(choice -> RaidEventRewards.physical(choice.reward)));
  }

  private static void reducePhysical(Choice choice) {
    if (RaidEventRewards.physical(choice.reward)) {
      choice.amount = choice.amount.divide(BigDecimal.valueOf(2L), 0, RoundingMode.UP);
    }
  }

  void attempt(UUID player, int budget) {
    if (this.manual) {
      for (Grant grant : this.data.grants.values()) {
        if (!grant.player.equals(player.toString()) || grant.status != Status.PENDING) continue;
        this.requested.add(grant.id);
      }
    }
    this.wake(player);
    this.tick(budget, player.toString());
  }

  void tick(int budget) {
    this.tick(budget, null);
  }

  private void tick(int budget, String owner) {
    if (this.failed || this.manual && this.requested.isEmpty()) {
      return;
    }
    if (this.manual) {
      budget = Math.min(budget, 1);
    }
    int started = 0;
    List<Grant> snapshot = List.copyOf(this.data.grants.values());
    if (snapshot.isEmpty()) {
      return;
    }
    int start = Math.floorMod(this.cursor, snapshot.size());
    for (int offset = 0; offset < snapshot.size() && started < budget; ++offset) {
      int index = (start + offset) % snapshot.size();
      Grant g = snapshot.get(index);
      this.cursor = (index + 1) % snapshot.size();
      if (owner != null && !g.player.equals(owner)
          || this.manual && !this.requested.contains(g.id)
          || g.status != Status.PENDING
          || this.busy.contains(g.id)
          || this.waiting(g)) continue;
      if (!this.online.test(UUID.fromString(g.player))) {
        if (!this.manual) continue;
        this.cancel(UUID.fromString(g.player));
        continue;
      }
      RaidRewardHandler handler = this.handlers.get(g.choice.reward.type);
      if (handler == null || !handler.available(g.choice.reward.reference)) {
        if (!this.manual) continue;
        this.requested.remove(g.id);
        continue;
      }
      if (this.busy.stream()
              .anyMatch(id -> this.data.grants.get((Object) id).player.equals(g.player))
          || !this.prepared(g, handler)) continue;
      this.busy.add(g.id);
      ++started;
      this.resolve(g, new Random(g.id.hashCode()))
          .whenCompleteAsync(
              (choice, error) -> {
                if (error != null) {
                  this.busy.remove(g.id);
                  this.defer(g);
                  this.warnOnce(g, error.toString());
                  return;
                }
                try {
                  if (choice == null) {
                    this.requested.remove(g.id);
                    g.status = Status.SKIPPED;
                    this.log(g, "Duplicata sem alternativa: ignorada");
                    this.save();
                    this.busy.remove(g.id);
                    return;
                  }
                  if (!g.resolved) {
                    g.choice = choice;
                    g.resolved = true;
                    this.log(g, "Resolução de duplicata: " + choice.reward.id);
                    this.save();
                  }
                  this.deliver(g);
                } catch (Throwable failure) {
                  this.failed = true;
                  this.busy.remove(g.id);
                  this.audit.accept("Journal suspenso: " + String.valueOf(failure));
                }
              },
              this.executor);
    }
  }

  private CompletionStage<Choice> resolve(Grant g, Random random) {
    if (g.resolved || !g.choice.reward.cosmetic()) {
      return CompletableFuture.completedFuture(g.choice);
    }
    return this.owned(g, g.choice)
        .thenComposeAsync(
            owned -> {
              if (!owned.booleanValue()) {
                return CompletableFuture.completedFuture(g.choice);
              }
              this.log(g, "Cosmético já possuído: " + g.choice.reward.reference);
              if (g.policy.policy == RaidRewardSettings.Duplicate.SKIP) {
                return CompletableFuture.completedFuture(null);
              }
              if (g.policy.policy == RaidRewardSettings.Duplicate.COMPENSATE) {
                return CompletableFuture.completedFuture(this.compensation(g, random));
              }
              return this.reroll(g, random, 0, new HashSet<String>());
            },
            this.executor);
  }

  private CompletionStage<Boolean> owned(Grant g, Choice c) {
    RaidRewardHandler handler = this.handlers.get(c.reward.type);
    if (handler == null || !handler.available(c.reward.reference)) {
      return CompletableFuture.failedFuture(
          new IllegalStateException("Provedor cosmético indisponível"));
    }
    return handler
        .owns(UUID.fromString(g.player), c.reward.reference)
        .thenApplyAsync(
            value ->
                value != false
                    || this.data
                        .unlocks
                        .getOrDefault(g.player, Set.of())
                        .contains(c.reward.type + ":" + c.reward.reference),
            this.executor);
  }

  private CompletionStage<Choice> reroll(
      Grant g, Random random, int attempt, Set<String> excluded) {
    List<Choice> available =
        g.alternatives.stream()
            .filter(c -> !excluded.contains(c.reward.id) && !c.reward.id.equals(g.originalReward))
            .filter(
                c -> {
                  RaidRewardHandler h = this.handlers.get(c.reward.type);
                  return h != null && h.available(c.reward.reference);
                })
            .toList();
    if (attempt >= g.policy.maximumAttempts || available.isEmpty()) {
      return CompletableFuture.completedFuture(this.compensation(g, random));
    }
    RaidRewardSettings.Reward selected =
        RaidRewardJournal.select(available.stream().map(c -> c.reward).toList(), random);
    Choice choice =
        available.stream().filter(c -> c.reward.id.equals(selected.id)).findFirst().orElseThrow();
    excluded.add(selected.id);
    if (random.nextDouble() >= choice.reward.chance) {
      return this.reroll(g, random, attempt + 1, excluded);
    }
    if (!choice.reward.cosmetic()) {
      return CompletableFuture.completedFuture(choice);
    }
    return this.owned(g, choice)
        .thenComposeAsync(
            owned ->
                owned != false
                    ? this.reroll(g, random, attempt + 1, excluded)
                    : CompletableFuture.completedFuture(choice),
            this.executor);
  }

  private Choice compensation(Grant g, Random random) {
    RaidRewardSettings.Reward r = g.policy.compensation;
    return r == null
        ? null
        : new Choice(
            r,
            RaidEventRewards.amount(
                r,
                BigDecimal.valueOf(random.nextLong(r.minimum, r.maximum + 1L)),
                g.event,
                g.eventCap));
  }

  private void deliver(Grant g) {
    CompletionStage<RaidRewardHandler.Result> future;
    if (this.manual && !this.requested.contains(g.id)) {
      this.busy.remove(g.id);
      return;
    }
    RaidRewardHandler h = this.handlers.get(g.choice.reward.type);
    if (h == null || !h.available(g.choice.reward.reference)) {
      this.busy.remove(g.id);
      return;
    }
    if (!this.prepared(g, h)) {
      this.busy.remove(g.id);
      return;
    }
    g.status = Status.IN_FLIGHT;
    this.save();
    try {
      future =
          h.deliver(UUID.fromString(g.player), g.id, g.choice.reward.reference, g.choice.amount);
    } catch (Throwable error2) {
      future = CompletableFuture.failedFuture(error2);
    }
    future.whenCompleteAsync(
        (result, error) -> {
          try {
            Status status =
                error != null || result == null || result == RaidRewardHandler.Result.UNCERTAIN
                    ? Status.UNCERTAIN
                    : (result == RaidRewardHandler.Result.APPLIED ? Status.DONE : Status.PENDING);
            this.commit(
                g,
                status,
                status == Status.PENDING
                    ? null
                    : "Entrega: "
                        + String.valueOf((Object) status)
                        + (String) (error == null ? "" : " " + String.valueOf(error)));
            if (status == Status.PENDING) {
              this.defer(g);
            } else {
              this.requested.remove(g.id);
              this.retryPlayers.remove(g.player);
              this.warned.remove(g.id);
            }
            if (g.status == Status.DONE) {
              try {
                this.delivered.accept(g);
                this.confirmed.accept(g);
              } catch (RuntimeException notification) {
                this.audit.accept("Aviso de entrega não enviado: " + g.id);
              }
            }
          } catch (Throwable failure) {
            this.failed = true;
            this.audit.accept("Journal suspenso: " + String.valueOf(failure));
          } finally {
            this.busy.remove(g.id);
          }
        },
        this.executor);
  }

  void review(String id, boolean paid, String reason) {
    Grant g = this.data.grants.get(id);
    if (g == null
        || g.status != Status.UNCERTAIN
        || reason == null
        || reason.isBlank()
        || reason.length() > 500) {
      throw new IllegalArgumentException("Entrega não incerta ou motivo inválido");
    }
    Status status = paid ? Status.DONE : Status.PENDING;
    this.commit(
        g,
        status,
        "Conferência administrativa: " + String.valueOf((Object) status) + " motivo=" + reason);
  }

  private void log(Grant g, String event) {
    String line =
        "[rewards] transaction="
            + g.id
            + " raid="
            + g.raid
            + " player="
            + g.player
            + " scope="
            + g.scope
            + " "
            + event;
    if (g.audit.size() < 100) {
      g.audit.add(event);
    }
    this.audit.accept(line);
  }

  private void save() {
    try {
      this.persist.run();
    } catch (RuntimeException error) {
      this.failed = true;
      throw error;
    }
  }

  static final class Grant {
    String id;
    String raid;
    String player;
    String scope;
    String difficulty;
    String originalReward;
    int rank;
    double contribution;
    Choice choice;
    List<Choice> alternatives = new ArrayList<Choice>();
    RaidRewardSettings.Policy policy;
    RaidEventPlan event;
    long eventCap = 1000000000L;
    Status status = Status.PENDING;
    boolean resolved;
    List<String> audit = new ArrayList<String>();

    Grant() {}
  }

  private record Retry(int failures, long until) {}

  static final class Choice {
    RaidRewardSettings.Reward reward;
    BigDecimal amount;

    Choice(RaidRewardSettings.Reward reward, BigDecimal amount) {
      this.reward = JsonFiles.copy(reward, RaidRewardSettings.Reward.class);
      this.amount = amount;
    }
  }

  static final class Data {
    Set<String> raids = new HashSet<String>();
    Map<String, Grant> grants = new LinkedHashMap<String, Grant>();
    Map<String, Set<String>> unlocks = new HashMap<String, Set<String>>();
    Map<String, List<Set<String>>> heldHistory = new HashMap<String, List<Set<String>>>();
    Map<String, String> heldHistoryRaid = new HashMap<String, String>();

    Data() {}

    void validate() {
      HeldItemPolicy.validateHistory(this.heldHistory);
      if (this.heldHistoryRaid == null) {
        throw new IllegalArgumentException("IDs do histórico de held items ausentes");
      }
      for (Map.Entry<String, String> entry : this.heldHistoryRaid.entrySet()) {
        UUID.fromString(entry.getKey());
        UUID.fromString(entry.getValue());
      }
      RaidRewardSettings.require(
          this.raids != null && this.grants != null && this.unlocks != null,
          "Journal modular ausente");
      for (Map.Entry<String, Grant> entry : this.grants.entrySet()) {
        Grant g = (Grant) entry.getValue();
        RaidRewardSettings.require(
            g != null
                && entry.getKey().equals(g.id)
                && g.status != null
                && g.choice != null
                && g.scope != null
                && Set.of("general", "special").contains(g.scope)
                && g.rank > 0
                && g.rank <= 1000000
                && RaidRewardSettings.probability(g.contribution)
                && g.alternatives != null
                && g.alternatives.size() <= 64
                && g.audit != null
                && g.policy != null
                && g.policy.policy != null
                && g.policy.maximumAttempts >= 1
                && g.policy.maximumAttempts <= 64
                && RaidRewardSettings.DIFFICULTIES.contains(g.difficulty)
                && g.originalReward != null,
            "Entrega modular inválida");
        UUID.fromString(g.id);
        UUID.fromString(g.player);
        UUID.fromString(g.raid);
        if (g.event != null) {
          g.event.validate();
          RaidRewardSettings.require(
              g.eventCap >= 1L && g.eventCap <= 1000000000L, "Limite de evento inválido");
        }
        Data.validateChoice(g.choice);
        for (Choice c : g.alternatives) {
          Data.validateChoice(c);
        }
      }
      for (Map.Entry<String, Set<String>> entry : this.unlocks.entrySet()) {
        UUID.fromString(entry.getKey());
        RaidRewardSettings.require(entry.getValue() != null, "Desbloqueios ausentes");
      }
    }

    private static void validateChoice(Choice c) {
      RaidRewardSettings.require(
          c != null
              && c.reward != null
              && c.amount != null
              && c.amount.signum() > 0
              && c.amount.compareTo(BigDecimal.valueOf(1000000000L)) <= 0,
          "Valor de entrega inválido");
      c.reward.validate();
    }
  }

  static enum Status {
    PENDING,
    IN_FLIGHT,
    DONE,
    UNCERTAIN,
    SKIPPED;
  }
}
