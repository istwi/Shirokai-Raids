package com.shirokai.raids;

import com.shirokai.raids.mixin.PlayerListAccessor;
import java.io.IOException;
import java.util.HashSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

public final class RaidLegacyInventory {
  public static final String KEY = "ShirokaiRaidInventory";

  private RaidLegacyInventory() {}

  public static boolean pending(ServerPlayer p) {
    return ((RaidInventoryAccess) ((Object) p)).shirokaiInventory() != null;
  }

  public static void recover(ServerPlayer p) throws IOException {
    ListTag items;
    Tag tag;
    RaidInventoryAccess access = (RaidInventoryAccess) ((Object) p);
    CompoundTag old = access.shirokaiInventory();
    if (old == null || !p.isAlive()) {
      return;
    }
    if (old.getInt("Version") != 1
        || !((tag = old.get("Items")) instanceof ListTag)
        || !(items = (ListTag) tag).isEmpty() && items.getElementType() != 10
        || old.getInt("Selected") < 0
        || old.getInt("Selected") > 8) {
      throw new IOException("Backup legado inválido; preservado para recuperação administrativa.");
    }
    HashSet<Integer> slots = new HashSet<Integer>();
    for (Tag tag2 : items) {
      CompoundTag item = (CompoundTag) tag2;
      int slot = item.getByte("Slot") & 0xFF;
      if ((slot < 36 || slot >= 100 && slot <= 103 || slot == 150)
          && slots.add(slot)
          && !ItemStack.parse(p.registryAccess(), tag2).filter(s -> !s.isEmpty()).isEmpty())
        continue;
      throw new IOException("Item legado indisponível; backup preservado.");
    }
    for (int i = 0; i < p.getInventory().getContainerSize(); ++i) {
      ItemStack stack = p.getInventory().getItem(i);
      if (stack.isEmpty() || RaidCapture.isBall(stack)) continue;
      throw new IOException(
          "Inventário atual não está vazio; backup legado preservado sem sobrescrever itens.");
    }
    if (!p.containerMenu.getCarried().isEmpty()
        && !RaidCapture.isBall(p.containerMenu.getCarried())) {
      throw new IOException("Esvazie o cursor para recuperar o inventário legado.");
    }
    RaidInventory.removeRaidBalls(p);
    p.getInventory().load(items);
    p.getInventory().selected = old.getInt("Selected");
    access.shirokaiInventory(null);
    RaidInventory.sync(p);
    try {
      ((PlayerListAccessor) ((Object) p.server.getPlayerList())).shirokaiSavePlayer(p);
      CompoundTag saved =
          NbtIo.readCompressed(
              p.server
                  .getWorldPath(LevelResource.PLAYER_DATA_DIR)
                  .resolve(String.valueOf(p.getUUID()) + ".dat"),
              NbtAccounter.unlimitedHeap());
      if (saved == null
          || saved.contains(KEY)
          || !saved.getList("Inventory", 10).equals(p.getInventory().save(new ListTag()))) {
        throw new IOException("Recuperação legada não confirmada em disco.");
      }
    } catch (IOException error) {
      access.shirokaiInventory(old);
      throw error;
    }
  }
}
