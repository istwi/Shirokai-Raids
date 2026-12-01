package com.shirokai.raids;

import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

public final class RaidInventory {
  private RaidInventory() {}

  public static boolean locked(ServerPlayer player) {
    return ShirokaiRaids.participating(player)
        || RaidLegacyInventory.pending(player)
        || RaidSessionInventory.active(player);
  }

  public static boolean emptyForEntry(ServerPlayer player) {
    return player.getInventory().items.stream().allMatch(ItemStack::isEmpty)
        && player.getOffhandItem().isEmpty()
        && player.containerMenu.getCarried().isEmpty();
  }

  public static void requireEmpty(ServerPlayer player) {
    if (RaidLegacyInventory.pending(player)) {
      throw new IllegalStateException(
          "Recupere o inventário do build anterior antes de entrar na raid.");
    }
    if (RaidSessionInventory.data(player) != null) {
      throw new IllegalStateException(
          "Aguarde a recuperação dos itens guardados antes de entrar novamente.");
    }
    if (!player.containerMenu.getCarried().isEmpty()) {
      throw new IllegalStateException(
          "Coloque o item do cursor em um slot antes de entrar na raid.");
    }
    if (player.isCreative() || player.isSpectator()) {
      throw new IllegalStateException(RaidMessages.msg("captura.sobrevivencia", new Object[0]));
    }
  }

  public static void requireParticipant(ServerPlayer player) {
    if (RaidLegacyInventory.pending(player)) {
      throw new IllegalStateException(
          "Recupere o inventário do build anterior antes de continuar na raid.");
    }
    if (player.isCreative() || player.isSpectator()) {
      throw new IllegalStateException(RaidMessages.msg("captura.sobrevivencia", new Object[0]));
    }
  }

  static void removeRaidBalls(ServerPlayer player) {
    for (int i = 0; i < player.getInventory().items.size(); ++i) {
      if (!RaidCapture.isBall(player.getInventory().getItem(i))) continue;
      player.getInventory().setItem(i, ItemStack.EMPTY);
    }
    if (RaidCapture.isBall(player.getOffhandItem())) {
      player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
    }
    if (RaidCapture.isBall(player.containerMenu.getCarried())) {
      player.containerMenu.setCarried(ItemStack.EMPTY);
    }
    RaidInventory.sync(player);
  }

  static void sync(ServerPlayer player) {
    player.getInventory().setChanged();
    player.inventoryMenu.broadcastChanges();
    player.containerMenu.sendAllDataToRemote();
    if (player.getInventory().selected >= 0 && player.getInventory().selected < 9) {
      player.connection.send(new ClientboundSetCarriedItemPacket(player.getInventory().selected));
    }
  }
}
