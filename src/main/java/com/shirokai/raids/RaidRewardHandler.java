package com.shirokai.raids;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface RaidRewardHandler {
  public boolean available(String var1);

  public default boolean ready(
      UUID player, String transaction, String reference, BigDecimal amount) {
    return true;
  }

  public default boolean hasReceipt(UUID player, String transaction) {
    return false;
  }

  public default CompletionStage<Boolean> confirmReceipt(UUID player, String transaction) {
    return CompletableFuture.completedFuture(false);
  }

  public default boolean retrySafe() {
    return false;
  }

  public default CompletionStage<Boolean> owns(UUID player, String reference) {
    return CompletableFuture.completedFuture(false);
  }

  public CompletionStage<Result> deliver(UUID var1, String var2, String var3, BigDecimal var4);

  public static interface Registry {
    public void register(String var1, RaidRewardHandler var2);
  }

  public static interface Provider {
    public void register(Registry var1);
  }

  public static enum Result {
    APPLIED,
    RETRY,
    UNCERTAIN;
  }
}
