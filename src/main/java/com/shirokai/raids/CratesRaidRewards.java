package com.shirokai.raids;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

final class CratesRaidRewards implements RaidRewardHandler {
  private final MinecraftServer server;
  private final BooleanSupplier enabled;
  private Object tokens;

  CratesRaidRewards(MinecraftServer server, BooleanSupplier enabled) {
    this.server = server;
    this.enabled = enabled;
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

  private Object crate(String id) throws ReflectiveOperationException {
    Class<?> owner = Class.forName("dev.shirokaicrates.ShirokaiCrates");
    Object service = owner.getMethod("service", new Class[0]).invoke(null, new Object[0]);
    if (service == null
        || !((Boolean)
                service
                    .getClass()
                    .getMethod("healthy", new Class[0])
                    .invoke(service, new Object[0]))
            .booleanValue()) {
      return null;
    }
    Object snapshot =
        service.getClass().getMethod("snapshot", new Class[0]).invoke(service, new Object[0]);
    return ((Map)
            snapshot.getClass().getMethod("crates", new Class[0]).invoke(snapshot, new Object[0]))
        .get(id);
  }

  @Override
  public boolean available(String reference) {
    if (!this.enabled.getAsBoolean() || !FabricLoader.getInstance().isModLoaded("shirokaicrates")) {
      return false;
    }
    try {
      return this.crate(reference) != null
          && Files.isRegularFile(
              this.server
                  .getWorldPath(LevelResource.ROOT)
                  .resolve("shirokaicrates/token-secret.bin"),
              new LinkOption[0]);
    } catch (LinkageError | ReflectiveOperationException | RuntimeException unavailable) {
      return false;
    }
  }

  ItemStack template(String reference) throws ReflectiveOperationException {
    Object crate = this.crate(reference);
    if (crate == null) {
      throw new IllegalStateException("Crate indisponível: " + reference);
    }
    Path secret =
        this.server.getWorldPath(LevelResource.ROOT).resolve("shirokaicrates/token-secret.bin");
    if (!Files.isRegularFile(secret, new LinkOption[0]) || Files.isSymbolicLink(secret)) {
      throw new IllegalStateException("Secret original de crates indisponível");
    }
    Class<?> factory = Class.forName("dev.shirokaicrates.service.Tokens");
    if (this.tokens == null) {
      this.tokens = factory.getConstructor(Path.class).newInstance(secret);
    }
    Class<?> model = Class.forName("dev.shirokaicrates.config.Models$Crate");
    ItemStack stack =
        (ItemStack)
            factory
                .getMethod("create", model, Boolean.TYPE, Integer.TYPE)
                .invoke(this.tokens, crate, true, 1);
    if (!((Boolean)
            factory
                .getMethod("matches", ItemStack.class, model, Boolean.TYPE)
                .invoke(this.tokens, stack, crate, true))
        .booleanValue()) {
      throw new IllegalStateException("Fábrica de crates recusou seu próprio fragmento");
    }
    return stack;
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
      RewardDelivery.Transfer transfer = target.plan(this.template(reference), count);
      return transfer != null && transfer.count() == count;
    } catch (Exception invalid) {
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
      PlayerRewardTarget target = new PlayerRewardTarget(this.server, player, "shirokai_modular:");
      if (!target.received(transaction)) {
        int count = amount.intValueExact();
        RewardDelivery.Transfer transfer = target.plan(this.template(reference), count);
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
