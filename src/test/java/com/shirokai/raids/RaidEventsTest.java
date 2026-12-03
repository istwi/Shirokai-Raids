package com.shirokai.raids;

import static org.junit.jupiter.api.Assertions.*;

import com.shirokai.raids.core.RaidDamageTracker;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class RaidEventsTest {
  RaidRewardSettings.Reward reward(String type, String reference, int amount) {
    var r = new RaidRewardSettings.Reward("test_" + type, type, reference, amount, amount);
    r.baseMultiplier = 1;
    r.damageMultiplier = 0;
    return r;
  }

  RaidRewardJournal.Data award(RaidRewardSettings settings, Random random) {
    var data = new RaidRewardJournal.Data();
    var journal = new RaidRewardJournal(data, () -> {}, Runnable::run, s -> {});
    journal.manual(true);
    journal.award(
        new UUID(0, 9).toString(),
        "boss",
        "normal",
        100,
        List.of(new RaidDamageTracker.Entry(new UUID(0, 1), "P", 100, 1, 1, Set.of())),
        settings,
        random);
    return data;
  }

  RaidRewardSettings settings(RaidRewardSettings.Reward r) {
    var s = RaidRewardSettings.defaults();
    s.general.pools.put("normal", List.of(r));
    s.top3.chances.put("normal", List.of(0d, 0d, 0d));
    s.event = new RaidEventPlan();
    return s;
  }

  @Test
  void dropDoublesProbabilityAndPreservesRelease035QuantityReduction() {
    var r = reward("item", "minecraft:diamond", 4);
    r.chance = .15;
    var s = settings(r);
    s.event.drop = 2;
    var d =
        award(
            s,
            new Random() {
              public double nextDouble() {
                return .25;
              }
            });
    assertEquals(1, d.grants.size());
    assertEquals(new BigDecimal(2), d.grants.values().iterator().next().choice.amount);
  }

  @Test
  void probabilityCapsAtOne() {
    var r = reward("fragment", "caixa_inicial_rara", 1);
    var e = new RaidEventPlan();
    e.drop = 10;
    assertEquals(1, RaidEventRewards.chance(r, .9, e));
    assertEquals(0, RaidEventRewards.chance(r, 0, e));
  }

  @Test
  void dollarsDoNotGainDropOrTokenMultipliers() {
    var r = reward("currency", "impactor:dollars", 75);
    var s = settings(r);
    s.event.drop = 10;
    s.event.tokens = 10;
    s.event.rage = true;
    var g = award(s, new Random(2)).grants.values().iterator().next();
    assertEquals(new BigDecimal(75), g.choice.amount);
    assertEquals(1, RaidEventRewards.chance(r, 1, s.event));
  }

  @Test
  void tokenMultiplierAppliesToFinalInterpolatedAmountOnce() {
    var r = reward("currency", "impactor:tokens", 5);
    r.maximum = 25;
    var s = settings(r);
    s.event.tokens = 2;
    var data = new RaidRewardJournal.Data();
    var j = new RaidRewardJournal(data, () -> {}, Runnable::run, x -> {});
    j.award(
        UUID.randomUUID().toString(),
        "boss",
        "normal",
        100,
        List.of(new RaidDamageTracker.Entry(new UUID(0, 1), "P", 25, 1, 1, Set.of())),
        s,
        new Random(2));
    assertEquals(new BigDecimal(20), data.grants.values().iterator().next().choice.amount);
  }

  @Test
  void rageRaisesItemsAndTokensButNotFragmentCount() {
    var e = new RaidEventPlan();
    e.rage = true;
    e.tokens = 2;
    assertEquals(
        new BigDecimal(5),
        RaidEventRewards.amount(reward("item", "minecraft:apple", 3), new BigDecimal(3), e, 100));
    assertEquals(
        new BigDecimal(9),
        RaidEventRewards.amount(
            reward("currency", "impactor:tokens", 3), new BigDecimal(3), e, 100));
    assertEquals(
        new BigDecimal(3),
        RaidEventRewards.amount(reward("fragment", "caixa_epica", 3), new BigDecimal(3), e, 100));
  }

  @Test
  void eventAmountsRespectSafetyCaps() {
    var e = new RaidEventPlan();
    e.rage = true;
    e.tokens = 10;
    assertEquals(
        new BigDecimal(100),
        RaidEventRewards.amount(
            reward("currency", "impactor:tokens", 90), new BigDecimal(90), e, 100));
  }

  @Test
  void topThreeDoublesCombinedPhysicalProbability() {
    var r = reward("item", "minecraft:apple", 1);
    r.chance = .5;
    var s = settings(reward("currency", "impactor:tokens", 1));
    s.special.pools.put("normal", List.of(r));
    s.top3.chances.put("normal", List.of(.2, .1, .05));
    s.event.drop = 2;
    assertEquals(
        1,
        award(
                s,
                new Random() {
                  public double nextDouble() {
                    return .15;
                  }
                })
            .grants
            .values()
            .stream()
            .filter(g -> g.scope.equals("special"))
            .count());
    assertEquals(
        0,
        award(
                s,
                new Random() {
                  public double nextDouble() {
                    return .21;
                  }
                })
            .grants
            .values()
            .stream()
            .filter(g -> g.scope.equals("special"))
            .count());
  }

  @Test
  void eventSnapshotSurvivesReloadWithoutRerolling() {
    var s = settings(reward("currency", "impactor:tokens", 5));
    s.event.tokens = 2;
    var data = award(s, new Random(1));
    s.event.tokens = 10;
    var loaded = JsonFiles.copy(data, RaidRewardJournal.Data.class);
    loaded.validate();
    assertEquals(new BigDecimal(10), loaded.grants.values().iterator().next().choice.amount);
    assertEquals(2, loaded.grants.values().iterator().next().event.tokens);
  }

  @Test
  void noEventDefaultsRemainUnmodified() {
    var r = reward("item", "minecraft:apple", 3);
    assertEquals(new BigDecimal(3), RaidEventRewards.amount(r, new BigDecimal(3), null, 100));
    assertEquals(.3, RaidEventRewards.chance(r, .3, null));
  }

  @Test
  void perfectIvMaskHasExactlyRequestedBitsAndIsStable() {
    for (int n = 0; n <= 6; n++) {
      var p = new RaidEventPlan();
      p.seed = 91;
      p.perfectIvs = n;
      assertEquals(n, Integer.bitCount(p.ivMask()));
      assertEquals(p.ivMask(), RaidEvents.copy(p).ivMask());
    }
  }

  @Test
  void validatesFiniteAndBoundedValues() {
    var p = new RaidEventPlan();
    p.shiny = Double.NaN;
    assertThrows(IllegalArgumentException.class, p::validate);
    p.shiny = .1;
    p.drop = 11;
    assertThrows(IllegalArgumentException.class, p::validate);
    p.drop = 2;
    p.perfectIvs = 7;
    assertThrows(IllegalArgumentException.class, p::validate);
    p.perfectIvs = 3;
    p.validate();
  }

  @Test
  void invalidInvasionCombinationIsRejected() {
    var p = new RaidEventPlan();
    p.invasion = true;
    p.rarity = "normal";
    assertThrows(IllegalArgumentException.class, p::validate);
    p.rarity = "lendario";
    p.validate();
  }

  @Test
  void ordinaryPlayersOnlyGainReadAndVoteRoutes() {
    assertFalse(RaidCommands.allowedDuringRaid("raid eventos"));
    assertFalse(RaidCommands.allowedDuringRaid("raid votar 2"));
    for (var s :
        List.of(
            "raid evento drop 2",
            "raid iniciar supremo",
            "raid eventos foo",
            "raid votar 0",
            "raid votar 1 extra",
            "op player")) assertFalse(RaidCommands.allowedDuringRaid(s));
  }

  @Test
  void oldStateGetsEmptyEventDefaults() {
    var old = new com.google.gson.Gson().fromJson("{\"nextRaid\":1}", RaidState.class);
    old.validate();
    assertFalse(old.events.next.configured());
  }

  @Test
  void plannedChainRoundTrips() {
    var e = new RaidEventState();
    e.next.duo = true;
    e.next.chainId = UUID.randomUUID().toString();
    e.second = RaidEvents.copy(e.next);
    e.second.stage = 2;
    e.chainRaid = UUID.randomUUID().toString();
    var restored = JsonFiles.copy(e, RaidEventState.class);
    restored.validate();
    assertEquals(e.next.chainId, restored.second.chainId);
  }
}
