package com.shirokai.raids;

import com.shirokai.raids.mixin.PlayerListAccessor;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

/** Inventory and its restoration marker are committed together in vanilla playerdata. */
public final class RaidSessionInventory {
  public static final String KEY = "ShirokaiRaidSessionInventory";

  private RaidSessionInventory() {}

  static CompoundTag data(ServerPlayer player) {
    return ((RaidInventoryAccess) player).shirokaiSessionInventory();
  }

  static void data(ServerPlayer player, CompoundTag value) {
    ((RaidInventoryAccess) player).shirokaiSessionInventory(value);
  }

  static boolean active(ServerPlayer player) {
    var saved = data(player);
    // Unknown/corrupt snapshots also keep the inventory locked for recovery.
    return saved != null && (saved.getInt("Version") != 1 || !saved.getBoolean("Restored"));
  }

  static void store(ServerPlayer player) throws IOException {
    if (data(player) != null || RaidLegacyInventory.pending(player)) {
      throw new IOException("Há um inventário pendente de recuperação; entrada cancelada.");
    }
    if (!player.containerMenu.getCarried().isEmpty()) {
      throw new IOException("Coloque o item do cursor em um slot antes de entrar na raid.");
    }
    player.closeContainer();
    var saved = new CompoundTag();
    saved.putInt("Version", 1);
    saved.putInt("Selected", player.getInventory().selected);
    saved.put("Items", player.getInventory().save(new ListTag()));
    saved.putBoolean("Restored", false);
    data(player, saved);
    player.getInventory().clearContent();
    RaidInventory.sync(player);
    // On failure keep the snapshot and the empty inventory locked, and recover the return.
    save(player);
  }

  static void validate(ServerPlayer player, CompoundTag saved) throws IOException {
    if (saved.getInt("Version") != 1
        || !saved.contains("Items", Tag.TAG_LIST)
        || saved.getInt("Selected") < 0
        || saved.getInt("Selected") > 8) {
      throw new IOException("Inventário guardado inválido; dados preservados.");
    }
    var items = saved.getList("Items", Tag.TAG_COMPOUND);
    if (!saved.getList("Items", Tag.TAG_COMPOUND).equals(saved.get("Items"))) {
      throw new IOException("Lista do inventário inválida; dados preservados.");
    }
    var slots = new HashSet<Integer>();
    for (Tag tag : items) {
      int slot = ((CompoundTag) tag).getByte("Slot") & 255;
      if (!(slot < 36 || slot >= 100 && slot <= 103 || slot == 150)
          || !slots.add(slot)
          || ItemStack.parse(player.registryAccess(), tag).filter(s -> !s.isEmpty()).isEmpty()) {
        throw new IOException("Item guardado indisponível; backup preservado.");
      }
    }
    if (saved.contains("Overflow") && !saved.contains("Overflow", Tag.TAG_LIST)) {
      throw new IOException("Pendências do inventário inválidas; dados preservados.");
    }
    if (saved.contains("Overflow")) {
      if (!saved.getList("Overflow", Tag.TAG_COMPOUND).equals(saved.get("Overflow"))) {
        throw new IOException("Pendências do inventário inválidas; dados preservados.");
      }
      for (Tag tag : saved.getList("Overflow", Tag.TAG_COMPOUND)) {
        if (ItemStack.parse(player.registryAccess(), tag).filter(s -> !s.isEmpty()).isEmpty()) {
          throw new IOException("Item pendente indisponível; backup preservado.");
        }
      }
    }
  }

  static void restore(ServerPlayer player) throws IOException {
    CompoundTag original = data(player);
    if (original == null) return;
    validate(player, original);
    if (original.getBoolean("Restored")) return;
    if (!player.isAlive()) throw new IOException("Aguardando respawn para restaurar inventário.");
    if (!player.containerMenu.getCarried().isEmpty()) {
      throw new IOException("Aguardando liberar o cursor para restaurar inventário.");
    }
    ListTag before = player.getInventory().save(new ListTag());
    int selected = player.getInventory().selected;
    var extras = new ListTag();
    for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
      var stack = player.getInventory().getItem(slot);
      if (!stack.isEmpty() && !RaidCapture.isBall(stack))
        extras.add(stack.save(player.registryAccess()));
    }
    var next = original.copy();
    next.putBoolean("Restored", true);
    next.put("Overflow", extras);
    try {
      player.getInventory().clearContent();
      player.getInventory().load(original.getList("Items", Tag.TAG_COMPOUND));
      player.getInventory().selected = original.getInt("Selected");
      data(player, next);
      RaidInventory.sync(player);
      save(player);
    } catch (IOException | RuntimeException error) {
      player.getInventory().clearContent();
      player.getInventory().load(before);
      player.getInventory().selected = selected;
      data(player, original);
      RaidInventory.sync(player);
      throw error;
    }
  }

  /** Called only outside the raid; leftover arena items never replace original slots. */
  static void flush(ServerPlayer player) throws IOException {
    if (ShirokaiRaids.participating(player)) return;
    restore(player);
    CompoundTag original = data(player);
    if (original == null) return;
    validate(player, original);
    ListTag before = player.getInventory().save(new ListTag());
    int selected = player.getInventory().selected;
    var remaining = new ListTag();
    try {
      for (Tag tag : original.getList("Overflow", Tag.TAG_COMPOUND)) {
        var stack = ItemStack.parse(player.registryAccess(), tag).orElseThrow();
        player.getInventory().add(stack);
        if (!stack.isEmpty()) remaining.add(stack.save(player.registryAccess()));
      }
      if (!remaining.isEmpty()
          && remaining.equals(original.getList("Overflow", Tag.TAG_COMPOUND))
          && before.equals(player.getInventory().save(new ListTag()))) return;
      var next = original.copy();
      next.put("Overflow", remaining);
      data(player, remaining.isEmpty() ? null : next);
      RaidInventory.sync(player);
      save(player);
    } catch (IOException | RuntimeException error) {
      player.getInventory().clearContent();
      player.getInventory().load(before);
      player.getInventory().selected = selected;
      data(player, original);
      RaidInventory.sync(player);
      throw error;
    }
  }

  static void save(ServerPlayer player) throws IOException {
    ((PlayerListAccessor) player.server.getPlayerList()).shirokaiSavePlayer(player);
    CompoundTag disk =
        NbtIo.readCompressed(
            player
                .server
                .getWorldPath(LevelResource.PLAYER_DATA_DIR)
                .resolve(player.getUUID() + ".dat"),
            NbtAccounter.unlimitedHeap());
    var expected = data(player);
    if (disk == null) throw new IOException("Inventário não confirmado em disco: playerdata ausente; recuperação preservada.");
    if (!disk.contains("Inventory", Tag.TAG_LIST))
      throw new IOException("Inventário não confirmado em disco: lista Inventory ausente; recuperação preservada.");
    if (!disk.getList("Inventory", Tag.TAG_COMPOUND).equals(disk.get("Inventory")))
      throw new IOException("Inventário não confirmado em disco: lista Inventory com tipo inválido; recuperação preservada.");
    String inventoryProblem = inventoryDifference(player, disk.getList("Inventory", Tag.TAG_COMPOUND));
    if (inventoryProblem != null)
      throw new IOException("Inventário não confirmado em disco: " + inventoryProblem + "; recuperação preservada.");
    if (!disk.contains("SelectedItemSlot", Tag.TAG_INT)
        || disk.getInt("SelectedItemSlot") != player.getInventory().selected)
      throw new IOException("Inventário não confirmado em disco: SelectedItemSlot divergente (disco="
          + (disk.contains("SelectedItemSlot", Tag.TAG_INT) ? disk.getInt("SelectedItemSlot") : "ausente")
          + ", memória=" + player.getInventory().selected + "); recuperação preservada.");
    if (expected == null ? disk.contains(KEY) : !expected.equals(disk.get(KEY)))
      throw new IOException("Inventário não confirmado em disco: marcador de recuperação divergente (memória="
          + (expected == null ? "ausente" : expected.getBoolean("Restored") ? "restaurado" : "pendente")
          + ", disco=" + (!disk.contains(KEY) ? "ausente" : disk.getCompound(KEY).getBoolean("Restored") ? "restaurado" : "pendente")
          + "); recuperação preservada.");
  }

  /** Compare persisted slot, count and all decoded components, independent of NBT entry order. */
  static String inventoryDifference(ServerPlayer player, ListTag disk) {
    Map<Integer, ItemStack> slots = new HashMap<>();
    for (Tag entry : disk) {
      if (!(entry instanceof CompoundTag item) || !item.contains("Slot", Tag.TAG_BYTE))
        return "entrada Inventory sem slot válido";
      int slot = item.getByte("Slot") & 255;
      if (!(slot < 36 || slot >= 100 && slot <= 103 || slot == 150) || slots.containsKey(slot))
        return "slot Inventory inválido ou duplicado: " + slot;
      var parsed = ItemStack.parse(player.registryAccess(), item);
      if (parsed.isEmpty() || parsed.get().isEmpty()) return "item Inventory ilegível no slot " + slot;
      slots.put(slot, parsed.get());
    }
    var live = player.getInventory().save(new ListTag());
    if (slots.size() != live.size()) return "quantidade de slots divergente (disco=" + slots.size() + ", memória=" + live.size() + ")";
    for (Tag entry : live) {
      var item = (CompoundTag) entry;
      int slot = item.getByte("Slot") & 255;
      ItemStack saved = slots.get(slot);
      if (saved == null) return "slot ausente no disco: " + slot;
      var current = ItemStack.parse(player.registryAccess(), item);
      if (current.isEmpty() || !ItemStack.matches(saved, current.get()))
        return "item ou componentes divergentes no slot " + slot;
    }
    return null;
  }
}
