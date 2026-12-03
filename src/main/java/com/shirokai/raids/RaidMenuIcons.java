package com.shirokai.raids;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

final class RaidMenuIcons {
  private RaidMenuIcons() {}

  static Item cobblemon(String path, Item fallback) {
    Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("cobblemon", path));
    return item == Items.AIR ? fallback : item;
  }
}
