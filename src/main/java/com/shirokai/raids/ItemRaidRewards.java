package com.shirokai.raids;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

final class ItemRaidRewards implements RaidRewardHandler {
  private final MinecraftServer server;

  ItemRaidRewards(MinecraftServer server) {
    this.server = server;
  }

  @Override
  public boolean hasReceipt(UUID owner, String transaction) {
    ServerPlayer player = this.server.getPlayerList().getPlayer(owner);
    return player != null
        && new PlayerRewardTarget(this.server, player, "shirokai_modular:").received(transaction);
  }

  @Override
  public CompletionStage<Boolean> confirmReceipt(UUID owner, String transaction) {
    try {
      return CompletableFuture.completedFuture(
          PlayerRewardTarget.confirmExistingReceipt(this.server, owner, transaction));
    } catch (Exception e) {
      return CompletableFuture.failedFuture(e);
    }
  }

  @Override
  public boolean retrySafe() {
    return true;
  }

  @Override
  public boolean available(String reference) {
    ResourceLocation id = ResourceLocation.tryParse(reference);
    return id != null
        && BuiltInRegistries.ITEM.containsKey(id)
        && BuiltInRegistries.ITEM.get(id) != Items.AIR;
  }

  @Override
  public boolean ready(UUID id, String transaction, String reference, BigDecimal amount) {
    ServerPlayer player = this.server.getPlayerList().getPlayer(id);
    if (player == null || RaidInventory.locked(player) || !this.available(reference)) {
      return false;
    }
    try {
      PlayerRewardTarget target = new PlayerRewardTarget(this.server, player, "shirokai_modular:");
      if (target.received(transaction)) {
        return true;
      }
      int count = amount.intValueExact();
      RewardDelivery.Transfer transfer = target.plan(reference, count);
      return transfer != null && transfer.count() == count;
    } catch (RuntimeException invalid) {
      return true;
    }
  }

  @Override
  public CompletionStage<RaidRewardHandler.Result> deliver(
      UUID id, String transaction, String reference, BigDecimal amount) {
    ServerPlayer player = this.server.getPlayerList().getPlayer(id);
    if (player == null || RaidInventory.locked(player) || !this.available(reference)) {
      return CompletableFuture.completedFuture(RaidRewardHandler.Result.RETRY);
    }
    try {
      int count = amount.intValueExact();
      if (count < 1) {
        throw new IllegalArgumentException("Quantidade de item inválida");
      }
      PlayerRewardTarget target = new PlayerRewardTarget(this.server, player, "shirokai_modular:");
      if (!target.received(transaction)) {
        RewardDelivery.Transfer transfer = target.plan(reference, count);
        if (transfer == null || transfer.count() != count) {
          return CompletableFuture.completedFuture(RaidRewardHandler.Result.RETRY);
        }
        transfer.apply(transaction);
      }
      target.saveAndVerify(transaction);
      return CompletableFuture.completedFuture(RaidRewardHandler.Result.APPLIED);
    } catch (Exception error) {
      return CompletableFuture.failedFuture(error);
    }
  }
}
