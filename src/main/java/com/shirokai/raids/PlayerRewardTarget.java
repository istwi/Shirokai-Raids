package com.shirokai.raids;

import com.shirokai.raids.mixin.PlayerListAccessor;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

final class PlayerRewardTarget implements RewardDelivery.Target {
  private static final String PREFIX = "shirokai_delivery:";
  private final String prefix;
  private final MinecraftServer server;
  private final ServerPlayer player;

  PlayerRewardTarget(MinecraftServer server, ServerPlayer player) {
    this(server, player, PREFIX);
  }

  PlayerRewardTarget(MinecraftServer server, ServerPlayer player, String prefix) {
    this.prefix = prefix;
    this.server = server;
    this.player = player;
  }

  @Override
  public String player() {
    return this.player.getUUID().toString();
  }

  @Override
  public boolean received(String id) {
    return this.player.getTags().contains(this.prefix + id);
  }

  @Override
  public void forget(String id) {
    this.player.removeTag(this.prefix + id);
  }

  @Override
  public void prune(Set<String> outstanding) {
    for (String tag : Set.copyOf(this.player.getTags())) {
      if (!tag.startsWith(this.prefix)) continue;
      String id = tag.substring(this.prefix.length());
      try {
        UUID.fromString(id);
      } catch (IllegalArgumentException ignored) {
        continue;
      }
      if (outstanding.contains(id)) continue;
      this.player.removeTag(tag);
    }
  }

  @Override
  public RewardDelivery.Transfer plan(String item, int limit) {
    ResourceLocation id = ResourceLocation.tryParse(item);
    if (id == null
        || !BuiltInRegistries.ITEM.containsKey(id)
        || this.player.getTags().size() >= 1024) {
      return null;
    }
    ItemStack template = new ItemStack(BuiltInRegistries.ITEM.get(id));
    return this.plan(template, limit);
  }

  RewardDelivery.Transfer plan(ItemStack template, int limit) {
    if (template.isEmpty() || limit < 1 || this.player.getTags().size() >= 1024) {
      return null;
    }
    final Inventory inventory = this.player.getInventory();
    final LinkedHashMap<Integer, ItemStack> before = new LinkedHashMap<Integer, ItemStack>();
    final LinkedHashMap<Integer, ItemStack> after = new LinkedHashMap<Integer, ItemStack>();
    int remaining = limit;
    for (int pass = 0; pass < 2 && remaining > 0; ++pass) {
      for (int slot = 0; slot < inventory.items.size() && remaining > 0; ++slot) {
        ItemStack current = inventory.getItem(slot);
        if (pass != 0
            ? !current.isEmpty()
            : current.isEmpty() || !ItemStack.isSameItemSameComponents(current, template)) continue;
        int space =
            Math.min(template.getMaxStackSize(), inventory.getMaxStackSize()) - current.getCount();
        int count = Math.min(remaining, space);
        if (count <= 0) continue;
        before.put(slot, current.copy());
        ItemStack next = current.isEmpty() ? template.copy() : current.copy();
        next.setCount(current.getCount() + count);
        after.put(slot, next);
        remaining -= count;
      }
    }
    final int count = limit - remaining;
    if (count == 0) {
      return null;
    }
    return new RewardDelivery.Transfer() {

      @Override
      public int count() {
        return count;
      }

      @Override
      public void apply(String receipt) {
        try {
          after.forEach((slot, stack) -> inventory.setItem((int) slot, stack.copy()));
          if (!PlayerRewardTarget.this.player.addTag(PlayerRewardTarget.this.prefix + receipt)) {
            throw new IllegalStateException("Não foi possível registrar a entrega");
          }
          inventory.setChanged();
          PlayerRewardTarget.this.player.inventoryMenu.broadcastChanges();
        } catch (RuntimeException error) {
          before.forEach((slot, stack) -> inventory.setItem((int) slot, stack.copy()));
          PlayerRewardTarget.this.player.removeTag(PlayerRewardTarget.this.prefix + receipt);
          throw error;
        }
      }
    };
  }

  static boolean confirmExistingReceipt(MinecraftServer server, UUID owner, String transaction)
      throws IOException {
    String prefix = "shirokai_modular:";
    UUID.fromString(transaction);
    if (PlayerRewardTarget.savedReceipt(server, owner, prefix, transaction)) {
      return true;
    }
    ServerPlayer player = server.getPlayerList().getPlayer(owner);
    if (player == null || RaidInventory.locked(player)) {
      return false;
    }
    PlayerRewardTarget target = new PlayerRewardTarget(server, player, prefix);
    if (!target.received(transaction)) {
      return false;
    }
    target.saveAndVerify(transaction);
    return true;
  }

  private static boolean savedReceipt(MinecraftServer server, UUID owner, String prefix, String id)
      throws IOException {
    Path path =
        server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(String.valueOf(owner) + ".dat");
    if (!Files.exists(path, new LinkOption[0])) {
      return false;
    }
    if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, new LinkOption[0])) {
      throw new IOException("Arquivo do recibo inválido");
    }
    CompoundTag saved = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
    if (saved.hasUUID("UUID") && !saved.getUUID("UUID").equals(owner)) {
      throw new IOException("UUID salvo diverge do destinatário");
    }
    ListTag tags = saved.getList("Tags", 8);
    for (int i = 0; i < tags.size(); ++i) {
      if (!tags.getString(i).equals(prefix + id)) continue;
      try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE); ) {
        channel.force(true);
      }
      return true;
    }
    return false;
  }

  @Override
  public void saveAndVerify(String id) throws IOException {
    if (!this.received(id)) {
      throw new IOException("Entrega sem recibo em memória");
    }
    ((PlayerListAccessor) ((Object) this.server.getPlayerList())).shirokaiSavePlayer(this.player);
    if (PlayerRewardTarget.savedReceipt(this.server, this.player.getUUID(), this.prefix, id)) {
      return;
    }
    throw new IOException("Salvamento do inventário não confirmou o recibo; reserva preservada");
  }
}
