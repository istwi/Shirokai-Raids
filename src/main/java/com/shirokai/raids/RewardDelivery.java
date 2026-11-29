package com.shirokai.raids;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RewardDelivery {
  private final RaidState state;
  private final Runnable persist;
  private boolean failed;

  RewardDelivery(RaidState state, Runnable persist) {
    this.state = state;
    this.persist = persist;
  }

  int deliver(Target target, int budget) throws Exception {
    if (this.failed) {
      throw new IllegalStateException("Entregas suspensas; reinicie após conferir a persistência");
    }
    if (budget < 1) {
      throw new IllegalArgumentException("Orçamento de entregas inválido");
    }
    try {
      Transfer transfer;
      HashSet<String> outstanding = new HashSet<>();
      this.state.deliveries.forEach(
          (id, delivery) -> {
            if (delivery.player.equals(target.player())) {
              outstanding.add(id);
            }
          });
      target.prune(Set.copyOf(outstanding));
      int delivered = 0;
      int used = 0;
      for (String id2 : outstanding.stream().sorted().toList()) {
        if (used++ >= budget) {
          return delivered;
        }
        RaidState.Delivery reservation = this.state.deliveries.get(id2);
        if (!target.received(id2)) {
          transfer = target.plan(reservation.reward.item, reservation.reward.count);
          if (transfer == null || transfer.count() != reservation.reward.count) continue;
          transfer.apply(id2);
        }
        this.acknowledge(target, id2);
        delivered += reservation.reward.count;
      }
      List<RaidState.Pending> pending = this.state.pending.getOrDefault(target.player(), List.of());
      for (RaidState.Pending reward : List.copyOf(pending)) {
        if (used >= budget) break;
        transfer = target.plan(reward.item, reward.count);
        if (transfer == null) continue;
        if (transfer.count() < 1 || transfer.count() > reward.count) {
          throw new IllegalStateException("Plano de entrega inválido");
        }
        RaidState.Pending reserved =
            new RaidState.Pending(reward.raid, reward.item, transfer.count());
        this.state.deliveries.put(reserved.id, new RaidState.Delivery(target.player(), reserved));
        reward.count -= reserved.count;
        if (reward.count == 0) {
          pending.remove(reward);
        }
        this.persist.run();
        transfer.apply(reserved.id);
        this.acknowledge(target, reserved.id);
        delivered += reserved.count;
        ++used;
      }
      return delivered;
    } catch (Exception error) {
      this.failed = true;
      throw error;
    }
  }

  private void acknowledge(Target target, String id) throws Exception {
    target.saveAndVerify(id);
    this.state.deliveries.remove(id);
    this.persist.run();
    target.forget(id);
  }

  static interface Target {
    public String player();

    public boolean received(String var1);

    public Transfer plan(String var1, int var2);

    public void saveAndVerify(String var1) throws Exception;

    public void forget(String var1);

    public void prune(Set<String> var1);
  }

  static interface Transfer {
    public int count();

    public void apply(String var1);
  }
}
