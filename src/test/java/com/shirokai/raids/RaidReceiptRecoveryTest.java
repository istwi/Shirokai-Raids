package com.shirokai.raids;

import static org.junit.jupiter.api.Assertions.*;

import com.shirokai.raids.core.RaidDamageTracker;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;

class RaidReceiptRecoveryTest {
  private RaidRewardJournal.Data data() {
    var settings = RaidRewardSettings.defaults();
    settings.general.pools.put(
        "normal", List.of(new RaidRewardSettings.Reward("item", "item", "minecraft:apple", 4, 4)));
    settings.top3.chances.put("normal", List.of(0d, 0d, 0d));
    var data = new RaidRewardJournal.Data();
    new RaidRewardJournal(data, () -> {}, Runnable::run, line -> {})
        .award(
            UUID.randomUUID().toString(),
            "rayquaza",
            "normal",
            1000,
            List.of(new RaidDamageTracker.Entry(UUID.randomUUID(), "Owner", 1000, 1, 1, Set.of())),
            settings,
            new Random(1));
    return data;
  }

  static class ReceiptHandler implements RaidRewardHandler {
    int deliveries, proofs;
    boolean receipt = true;
    boolean failed;

    public boolean available(String r) {
      return true;
    }

    public boolean hasReceipt(UUID p, String tx) {
      return receipt;
    }

    public CompletionStage<Boolean> confirmReceipt(UUID p, String tx) {
      proofs++;
      return failed
          ? CompletableFuture.failedFuture(new java.io.IOException("playerdata unavailable"))
          : CompletableFuture.completedFuture(receipt);
    }

    public CompletionStage<Result> deliver(UUID p, String tx, String ref, BigDecimal amount) {
      deliveries++;
      return CompletableFuture.completedFuture(Result.APPLIED);
    }
  }

  @Test
  void confirmsUncertainFromReceiptWithoutGivingAnotherReward() {
    var data = data();
    var g = data.grants.values().iterator().next();
    g.status = RaidRewardJournal.Status.UNCERTAIN;
    var h = new ReceiptHandler();
    var writes = new AtomicInteger();
    var e = new RaidRewardJournal(data, writes::incrementAndGet, Runnable::run, line -> {});
    e.manual(true);
    e.register("item", h);
    var id = g.id;
    var amount = g.choice.amount;
    e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(RaidRewardJournal.Status.DONE, g.status);
    assertEquals(0, h.deliveries);
    assertEquals(1, writes.get());
    assertEquals(id, g.id);
    assertEquals(amount, g.choice.amount);
    e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(1, h.proofs);
  }

  @Test
  void absentReceiptAndUnsupportedCurrencyRemainUncertain() {
    for (boolean unsupported : List.of(false, true)) {
      var data = data();
      var g = data.grants.values().iterator().next();
      g.status = RaidRewardJournal.Status.UNCERTAIN;
      var h = new ReceiptHandler();
      h.receipt = false;
      var writes = new AtomicInteger();
      var e = new RaidRewardJournal(data, writes::incrementAndGet, Runnable::run, line -> {});
      e.register(
          "item",
          unsupported
              ? new RaidRewardHandler() {
                public boolean available(String r) {
                  return true;
                }

                public CompletionStage<Result> deliver(
                    UUID p, String tx, String ref, BigDecimal amount) {
                  throw new AssertionError("No automatic effect");
                }
              }
              : h);
      for (int i = 0; i < 100; i++) e.reconcile(UUID.fromString(g.player), 1);
      assertEquals(RaidRewardJournal.Status.UNCERTAIN, g.status);
      assertEquals(0, h.deliveries);
      assertEquals(0, writes.get());
    }
  }

  @Test
  void pendingWithPersistedReceiptIsReconciledWithoutManualResend() {
    var data = data();
    var g = data.grants.values().iterator().next();
    var h = new ReceiptHandler();
    var e = new RaidRewardJournal(data, () -> {}, Runnable::run, line -> {});
    e.manual(true);
    e.register("item", h);
    e.tick(4);
    assertEquals(0, h.deliveries);
    e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(RaidRewardJournal.Status.DONE, g.status);
    assertEquals(0, h.deliveries);
  }

  @Test
  void unavailablePlayerdataIsThrottledWithoutStatusOrInventoryChanges() {
    var data = data();
    var g = data.grants.values().iterator().next();
    g.status = RaidRewardJournal.Status.UNCERTAIN;
    var h = new ReceiptHandler();
    h.failed = true;
    var clock = new AtomicLong();
    var logs = new ArrayList<String>();
    var writes = new AtomicInteger();
    var e =
        new RaidRewardJournal(data, writes::incrementAndGet, Runnable::run, logs::add, clock::get);
    e.register("item", h);
    for (int i = 0; i < 1000; i++) {
      clock.set(i);
      e.reconcile(UUID.fromString(g.player), 1);
    }
    assertEquals(1, h.proofs);
    assertEquals(1, logs.size());
    clock.set(60000);
    e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(2, h.proofs);
    assertEquals(1, logs.size());
    assertEquals(0, writes.get());
    assertEquals(RaidRewardJournal.Status.UNCERTAIN, g.status);
  }

  @Test
  void failedJournalSaveDoesNotLoseUncertainOrLogFalseSuccess() {
    var data = data();
    var g = data.grants.values().iterator().next();
    g.status = RaidRewardJournal.Status.UNCERTAIN;
    var h = new ReceiptHandler();
    var logs = new ArrayList<String>();
    var e =
        new RaidRewardJournal(
            data,
            () -> {
              throw new IllegalStateException("read-only");
            },
            Runnable::run,
            logs::add);
    e.register("item", h);
    e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(RaidRewardJournal.Status.UNCERTAIN, g.status);
    assertTrue(logs.stream().noneMatch(s -> s.contains("finalização sem reenviar")));
    var next = new RaidRewardJournal(data, () -> {}, Runnable::run, line -> {});
    next.register("item", h);
    next.reconcile(UUID.fromString(g.player), 1);
    assertEquals(RaidRewardJournal.Status.DONE, g.status);
    assertEquals(0, h.deliveries);
  }

  @Test
  void failureAfterEffectBeforeJournalConfirmationRecoversWithoutDuplicate() {
    var data = data();
    var g = data.grants.values().iterator().next();
    var h = new ReceiptHandler();
    var writes = new AtomicInteger();
    var logs = new ArrayList<String>();
    var e =
        new RaidRewardJournal(
            data,
            () -> {
              if (writes.incrementAndGet() == 2)
                throw new IllegalStateException("save failed after effect");
            },
            Runnable::run,
            logs::add);
    e.register("item", h);
    e.tick(1);
    assertEquals(1, h.deliveries);
    assertEquals(RaidRewardJournal.Status.UNCERTAIN, g.status);
    assertTrue(logs.stream().noneMatch(s -> s.contains("Entrega: DONE")));
    var restored = JsonFiles.copy(data, RaidRewardJournal.Data.class);
    var next = new RaidRewardJournal(restored, () -> {}, Runnable::run, line -> {});
    next.register("item", h);
    next.reconcile(UUID.fromString(g.player), 1);
    assertEquals(RaidRewardJournal.Status.DONE, restored.grants.get(g.id).status);
    assertEquals(1, h.deliveries);
  }

  @Test
  void offlinePlayersAreNeverProbed() {
    var data = data();
    var g = data.grants.values().iterator().next();
    g.status = RaidRewardJournal.Status.UNCERTAIN;
    var h = new ReceiptHandler();
    var e = new RaidRewardJournal(data, () -> {}, Runnable::run, line -> {});
    e.online(id -> false);
    e.register("item", h);
    for (int i = 0; i < 1000; i++) e.reconcile(UUID.fromString(g.player), 1);
    assertEquals(0, h.proofs);
    assertEquals(RaidRewardJournal.Status.UNCERTAIN, g.status);
  }

  @Test
  void unprovenReceiptsCannotStarveLaterValidReceiptUnderBoundedBudget() {
    var data = data();
    var original = data.grants.values().iterator().next();
    data.grants.clear();
    String valid = "";
    for (int i = 0; i < 37; i++) {
      var g = JsonFiles.copy(original, RaidRewardJournal.Grant.class);
      g.id = UUID.randomUUID().toString();
      g.status = RaidRewardJournal.Status.UNCERTAIN;
      data.grants.put(g.id, g);
      valid = g.id;
    }
    final String target = valid;
    var clock = new AtomicLong();
    var e = new RaidRewardJournal(data, () -> {}, Runnable::run, line -> {}, clock::get);
    e.register(
        "item",
        new ReceiptHandler() {
          public CompletionStage<Boolean> confirmReceipt(UUID owner, String transaction) {
            return CompletableFuture.completedFuture(transaction.equals(target));
          }
        });
    for (int i = 0; i < 37; i++) {
      e.reconcile(UUID.fromString(original.player), 1);
      clock.addAndGet(5000);
    }
    assertEquals(RaidRewardJournal.Status.DONE, data.grants.get(target).status);
    assertEquals(
        36,
        data.grants.values().stream()
            .filter(g -> g.status == RaidRewardJournal.Status.UNCERTAIN)
            .count());
  }
}
