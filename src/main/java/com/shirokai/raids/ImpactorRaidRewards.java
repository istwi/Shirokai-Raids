package com.shirokai.raids;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.impactdev.impactor.api.economy.EconomyService;
import net.impactdev.impactor.api.economy.accounts.Account;
import net.impactdev.impactor.api.economy.currency.Currency;
import net.kyori.adventure.key.Key;

final class ImpactorRaidRewards implements RaidRewardHandler {
  private final BooleanSupplier enabled;

  ImpactorRaidRewards(BooleanSupplier enabled) {
    this.enabled = enabled;
  }

  @Override
  public boolean available(String reference) {
    if (!this.enabled.getAsBoolean() || !FabricLoader.getInstance().isModLoaded("impactor")) {
      return false;
    }
    try {
      return EconomyService.instance().currencies().currency(Key.key(reference)).isPresent();
    } catch (LinkageError | RuntimeException unavailable) {
      return false;
    }
  }

  @Override
  public CompletionStage<RaidRewardHandler.Result> deliver(
      UUID player, String transaction, String reference, BigDecimal amount) {
    if (!this.available(reference)) {
      return CompletableFuture.completedFuture(RaidRewardHandler.Result.RETRY);
    }
    EconomyService economy = EconomyService.instance();
    Currency currency = economy.currencies().currency(Key.key(reference)).orElseThrow();
    return economy
        .account(currency, player)
        .thenCompose(
            account ->
                account
                    .depositAsync(amount)
                    .thenCompose(
                        report ->
                            report.successful()
                                ? economy
                                    .save((Account) account)
                                    .thenApply(ignored -> RaidRewardHandler.Result.APPLIED)
                                : CompletableFuture.completedFuture(
                                    RaidRewardHandler.Result.UNCERTAIN)));
  }
}
