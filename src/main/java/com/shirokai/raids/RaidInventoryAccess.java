package com.shirokai.raids;

import net.minecraft.nbt.CompoundTag;

public interface RaidInventoryAccess {
  public CompoundTag shirokaiInventory();

  public void shirokaiInventory(CompoundTag var1);

  CompoundTag shirokaiSessionInventory();

  void shirokaiSessionInventory(CompoundTag value);
}
