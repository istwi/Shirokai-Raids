package com.shirokai.raids;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.shirokai.raids.core.RaidDamageTracker;
import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Release035Test {
  private RaidRewardSettings.Reward reward(String id, String type, String reference, long amount) {
    var reward = new RaidRewardSettings.Reward();
    reward.id = id;
    reward.type = type;
    reward.reference = reference;
    reward.minimum = amount;
    reward.maximum = amount;
    reward.chance = 1;
    reward.baseMultiplier = 1;
    reward.damageMultiplier = 0;
    return reward;
  }

  @Test
  void physicalRewardsAreCappedAtTwoWithoutDroppingCurrency() {
    var settings = RaidRewardSettings.defaults();
    settings.general.pools.put(
        "normal",
        List.of(
            reward("one", "item", "minecraft:apple", 3),
            reward("two", "fragment", "caixa_epica", 5),
            reward("three", "item", "minecraft:diamond", 8),
            reward("money", "currency", "impactor:dollars", 100)));
    settings.top3.chances.put("normal", List.of(0d, 0d, 0d));
    var data = new RaidRewardJournal.Data();
    var journal = new RaidRewardJournal(data, () -> {}, Runnable::run, message -> {});
    UUID player = UUID.randomUUID();
    journal.award(
        UUID.randomUUID().toString(),
        "boss",
        "normal",
        100,
        List.of(new RaidDamageTracker.Entry(player, "Player", 100, 1, 1, Set.of())),
        settings,
        new Random(1));
    assertEquals(3, data.grants.size());
    assertEquals(
        2, data.grants.values().stream().filter(RaidRewardJournal::usesPhysicalSlot).count());
    assertEquals(
        new BigDecimal(2),
        data.grants.values().stream()
            .filter(g -> g.choice.reward.id.equals("one"))
            .findFirst()
            .orElseThrow()
            .choice
            .amount);
    assertEquals(
        new BigDecimal(3),
        data.grants.values().stream()
            .filter(g -> g.choice.reward.id.equals("two"))
            .findFirst()
            .orElseThrow()
            .choice
            .amount);
    assertEquals(
        new BigDecimal(100),
        data.grants.values().stream()
            .filter(g -> g.choice.reward.id.equals("money"))
            .findFirst()
            .orElseThrow()
            .choice
            .amount);
  }

  @Test
  void recoveryOnlyAllowsExplicitAuthenticationRootsAndTheirRedirects() {
    var dispatcher = new CommandDispatcher<Object>();
    var login = dispatcher.register(LiteralArgumentBuilder.literal("login"));
    dispatcher.register(LiteralArgumentBuilder.literal("l").redirect(login));
    dispatcher.register(LiteralArgumentBuilder.literal("op"));
    assertTrue(RaidAuthentication.command(dispatcher, "/login secret", List.of("login")));
    assertTrue(RaidAuthentication.command(dispatcher, "l secret", List.of("login")));
    assertFalse(RaidAuthentication.command(dispatcher, "op Player", List.of("login")));
    assertFalse(
        RaidAuthentication.command(dispatcher, "login secret\nop Player", List.of("login")));
  }

  @Test
  void returnWaitsForVictoryCaptureAndActiveRaidUnlessReconnecting() {
    assertTrue(RaidReturnPolicy.due(true, true, true, true, true, true));
    assertTrue(RaidReturnPolicy.due(true, false, false, false, false, false));
    assertFalse(RaidReturnPolicy.due(false, true, false, false, false, false));
    assertFalse(RaidReturnPolicy.due(true, false, true, false, false, false));
    assertFalse(RaidReturnPolicy.due(true, false, false, true, false, false));
    assertFalse(RaidReturnPolicy.due(true, false, false, false, true, false));
    assertFalse(RaidReturnPolicy.due(true, false, false, false, false, true));
  }
}
