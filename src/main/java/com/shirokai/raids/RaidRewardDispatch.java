package com.shirokai.raids;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;

final class RaidRewardDispatch {
  private static RaidRewardJournal current;
  private static final Map<UUID, Long> clicks;

  RaidRewardDispatch() {}

  static void deliverQueued(Set<UUID> queue, ShirokaiRaids mod, MinecraftServer server) {
    Iterator<UUID> iterator = queue.iterator();
    if (!iterator.hasNext()) {
      return;
    }
    ServerPlayer player = server.getPlayerList().getPlayer(iterator.next());
    iterator.remove();
    if (player != null && !RaidInventory.locked(player) && mod.deliverRewards(player) > 0) {
      queue.add(player.getUUID());
    }
  }

  static void maintain(RaidState state, MinecraftServer server) {
    HashMap<String, Set<String>> outstanding = new HashMap<>();
    HashSet<String> online = new HashSet<String>();
    for (ServerPlayer serverPlayer : server.getPlayerList().getPlayers()) {
      online.add(serverPlayer.getUUID().toString());
    }
    if (current != null && current.matches(state.modularRewards)) {
      HashSet<UUID> ids = new HashSet<UUID>();
      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
        ids.add(player.getUUID());
      }
      current.reconcile(ids, 1);
    }
    for (RaidRewardJournal.Grant grant : state.modularRewards.grants.values()) {
      if (!online.contains(grant.player)
          || grant.status == RaidRewardJournal.Status.DONE
          || grant.status == RaidRewardJournal.Status.SKIPPED) continue;
      outstanding.computeIfAbsent(grant.player, k -> new HashSet()).add(grant.id);
    }
    for (ServerPlayer serverPlayer : server.getPlayerList().getPlayers()) {
      new PlayerRewardTarget(server, serverPlayer, "shirokai_modular:")
          .prune(outstanding.getOrDefault(serverPlayer.getUUID().toString(), Set.of()));
    }
  }

  static void requestOne(RaidState state, ServerPlayer player, String transaction) {
    if (current == null || !current.matches(state.modularRewards)) {
      return;
    }
    if (RaidInventory.locked(player)) {
      player.sendSystemMessage(
          Component.literal("Finalize a captura e saia da raid antes de resgatar."));
      return;
    }
    long now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    Long previous = clicks.get(player.getUUID());
    if (previous != null && now - previous < 5000L) {
      player.sendSystemMessage(
          Component.literal("Aguarde cinco segundos entre pedidos de resgate."));
      return;
    }
    clicks.put(player.getUUID(), now);
    current.reconcile(player.getUUID(), 1);
    boolean accepted = current.requestOne(player.getUUID(), transaction);
    player.sendSystemMessage(
        Component.literal(
            accepted
                ? "Pedido de resgate enviado. A entrega só é confirmada após salvar o recibo."
                : "Recompensa em processamento, em conferência ou já concluída. Atualize o menu."));
  }

  static String reason(RaidState state, ServerPlayer player, RaidRewardJournal.Grant grant) {
    if (grant.status == RaidRewardJournal.Status.UNCERTAIN) {
      return current != null && current.matches(state.modularRewards) && current.hasReceipt(grant)
          ? "Recibo encontrado; aguardando confirmação do salvamento"
          : "Sem recibo confirmado; conferência administrativa necessária";
    }
    if (grant.status == RaidRewardJournal.Status.IN_FLIGHT
        || current != null && current.matches(state.modularRewards) && current.processing(grant)) {
      return "Entrega em processamento; aguarde a confirmação";
    }
    if (RaidInventory.locked(player)) {
      return "Finalize a captura e saia da raid antes de receber itens";
    }
    if (current == null || !current.matches(state.modularRewards)) {
      return "Serviço de resgate indisponível";
    }
    RaidRewardHandler handler = current.handlers().get(grant.choice.reward.type);
    try {
      if (handler == null || !handler.available(grant.choice.reward.reference)) {
        return "Integração ou prêmio indisponível";
      }
      if (!handler.ready(
          player.getUUID(), grant.id, grant.choice.reward.reference, grant.choice.amount)) {
        return "Sem espaço ou inventário temporariamente bloqueado";
      }
      return "Clique neste prêmio para resgatar; confirmação aparece no chat";
    } catch (LinkageError | RuntimeException error) {
      return "Integração indisponível; pendência preservada";
    }
  }

  static String request(
      RaidRewardJournal journal, RaidState state, ServerPlayer player, int legacyDelivered) {
    if (journal != null) {
      journal.reconcile(player.getUUID(), 1);
      journal.attempt(player.getUUID(), 4);
    }
    int pending = state.pending.getOrDefault(player.getUUID().toString(), List.of()).size();
    int uncertain = 0;
    for (RaidState.Delivery delivery : state.deliveries.values()) {
      if (!delivery.player.equals(player.getUUID().toString())) continue;
      ++pending;
    }
    for (RaidRewardJournal.Grant grant : state.modularRewards.grants.values()) {
      if (!grant.player.equals(player.getUUID().toString())) continue;
      if (grant.status == RaidRewardJournal.Status.PENDING
          || grant.status == RaidRewardJournal.Status.IN_FLIGHT) {
        ++pending;
        continue;
      }
      if (grant.status != RaidRewardJournal.Status.UNCERTAIN) continue;
      ++uncertain;
    }
    if (pending == 0 && uncertain == 0) {
      return legacyDelivered > 0
          ? legacyDelivered + " item(ns) entregue(s). Nenhuma pendência restante."
          : "Você não tem recompensas pendentes.";
    }
    return "Pedido de entrega enviado. Na fila: "
        + pending
        + " recompensa(s). Em conferência: "
        + uncertain
        + ". "
        + (String) (legacyDelivered > 0 ? legacyDelivered + " item(ns) entregue(s). " : "")
        + "Veja /raid recompensas; cada entrega concluída é confirmada no chat.";
  }

  static void configure(RaidRewardJournal journal, MinecraftServer server) {
    RaidRewardDispatch.current = journal;
    clicks.clear();
    journal.manual(false);
    journal.online(id -> server.getPlayerList().getPlayer((UUID) id) != null);
    journal.onConfirmed(
        grant -> {
          AbstractContainerMenu patt0$temp;
          ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(grant.player));
          if (player != null && (patt0$temp = player.containerMenu) instanceof PendingRewardMenu) {
            PendingRewardMenu menu = (PendingRewardMenu) patt0$temp;
            menu.refreshReceipt();
          }
        });
    journal.onReconciled(
        grant -> {
          ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(grant.player));
          if (player != null) {
            player.sendSystemMessage(
                RaidMessages.chat(
                    "Recibo confirmado: pendência resolvida sem reenviar "
                        + ShirokaiRaids.rewardName(
                            grant.choice.reward.type, grant.choice.reward.reference)
                        + " x"
                        + String.valueOf(grant.choice.amount)));
            AbstractContainerMenu patt0$temp = player.containerMenu;
            if (patt0$temp instanceof PendingRewardMenu) {
              PendingRewardMenu menu = (PendingRewardMenu) patt0$temp;
              menu.refreshReceipt();
            }
          }
        });
    ServerPlayConnectionEvents.JOIN.register(
        (connection, sender, current) -> {
          if (current == server) {
            journal.wake(connection.getPlayer().getUUID());
            journal.reconcile(connection.getPlayer().getUUID(), 1);
          }
        });
    ServerPlayConnectionEvents.DISCONNECT.register(
        (connection, currentServer) -> {
          if (currentServer == server) {
            journal.cancel(connection.getPlayer().getUUID());
            clicks.remove(connection.getPlayer().getUUID());
          }
        });
  }

  static {
    clicks = new HashMap<UUID, Long>();
  }
}
