package com.shirokai.raids.mixin;

import com.shirokai.raids.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Persists legacy recovery and the current raid inventory separately. */
@Mixin(ServerPlayer.class)
public abstract class RaidInventoryMixin implements RaidInventoryAccess {
  @Unique private CompoundTag shirokai$legacy;

  @Unique private CompoundTag shirokai$session;

  public CompoundTag shirokaiSessionInventory() {
    return shirokai$session;
  }

  public void shirokaiSessionInventory(CompoundTag value) {
    shirokai$session = value;
  }

  public CompoundTag shirokaiInventory() {
    return shirokai$legacy;
  }

  public void shirokaiInventory(CompoundTag value) {
    shirokai$legacy = value;
  }

  @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
  private void shirokaiSave(CompoundTag tag, CallbackInfo ci) {
    if (shirokai$session != null) tag.put(RaidSessionInventory.KEY, shirokai$session.copy());
    if (shirokai$legacy != null) tag.put(RaidLegacyInventory.KEY, shirokai$legacy.copy());
  }

  @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
  private void shirokaiLoad(CompoundTag tag, CallbackInfo ci) {
    shirokai$session =
        tag.contains(RaidSessionInventory.KEY)
            ? tag.getCompound(RaidSessionInventory.KEY).copy()
            : null;
    shirokai$legacy =
        tag.contains(RaidLegacyInventory.KEY)
            ? tag.getCompound(RaidLegacyInventory.KEY).copy()
            : null;
  }

  @Inject(method = "restoreFrom", at = @At("TAIL"))
  private void shirokaiClone(ServerPlayer previous, boolean keepEverything, CallbackInfo ci) {
    var old = ((RaidInventoryAccess) previous).shirokaiInventory();
    shirokai$legacy = old == null ? null : old.copy();
    var session = ((RaidInventoryAccess) previous).shirokaiSessionInventory();
    shirokai$session = session == null ? null : session.copy();
  }
}
