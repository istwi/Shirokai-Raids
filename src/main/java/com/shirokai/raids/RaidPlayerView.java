package com.shirokai.raids;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.world.Container;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

enum RaidPlayerView {
  HISTORY("Histórico pessoal", null),
  PARTICIPATIONS("Ranking de participações", RaidArchive.Metric.PARTICIPATIONS),
  DAMAGE("Ranking de dano", RaidArchive.Metric.DAMAGE),
  VICTORIES("Ranking de vitórias", RaidArchive.Metric.VICTORIES),
  REWARDS("Recompensas pendentes", null);

  static final int PAGE_SIZE = 28;

  static int contentSlot(int index) {
    return 10 + index / 7 * 9 + index % 7;
  }

  static int contentIndex(int slot) {
    int column = slot % 9;
    return slot >= 9 && slot < 45 && column >= 1 && column <= 7
        ? (slot / 9 - 1) * 7 + column - 1 : -1;
  }

  static void frame(Container container) {
    for (int slot = 0; slot < 54; slot++) {
      if (contentIndex(slot) >= 0) continue;
      var pane = new ItemStack(Items.GRAY_STAINED_GLASS_PANE);
      pane.set(DataComponents.CUSTOM_NAME, Component.literal(" "));
      container.setItem(slot, pane);
    }
  }

  static final int PREVIOUS = 47, LEFT_ACTION = 48, SLOT = 49, RIGHT_ACTION = 50, NEXT = 51;
  private final String label;
  private final RaidArchive.Metric metric;

  RaidPlayerView(String label, RaidArchive.Metric metric) {
    this.label = label;
    this.metric = metric;
  }

  static RaidPlayerView ranking(RaidArchive.Metric metric) {
    return switch (metric) {
      case PARTICIPATIONS -> PARTICIPATIONS;
      case DAMAGE -> DAMAGE;
      case VICTORIES -> VICTORIES;
    };
  }

  private boolean allowed(ServerPlayer player) {
    return this == REWARDS ? PendingRewardMenu.allowed(player) : RaidMenu.allowed(player, metric != null);
  }

  ItemStack selector(ServerPlayer player) {
    var stack = new ItemStack(Items.HOPPER);
    stack.set(DataComponents.CUSTOM_NAME, Component.literal("Filtrar por: ").withStyle(ChatFormatting.AQUA)
        .withStyle(style -> style.withItalic(false))
        .append(Component.literal(label).withStyle(ChatFormatting.WHITE)));
    var lines = new ArrayList<>(Arrays.stream(values()).filter(view -> view.allowed(player))
        .map(view -> (Component) Component.literal("➜ " + view.label)
            .withStyle(view == this ? ChatFormatting.GREEN : ChatFormatting.GRAY)
            .withStyle(style -> style.withItalic(false))).toList());
    lines.add(Component.literal("Esquerdo: próximo filtro").withStyle(ChatFormatting.AQUA)
        .withStyle(style -> style.withItalic(false)));
    lines.add(Component.literal("Direito: filtro anterior").withStyle(ChatFormatting.AQUA)
        .withStyle(style -> style.withItalic(false)));
    stack.set(DataComponents.LORE, new ItemLore(lines));
    return stack;
  }

  void cycle(ServerPlayer player, RaidState state, ZoneId zone, BooleanSupplier available, int direction) {
    openFrom(ordinal() + direction, direction, player, state, zone, available);
  }

  static void openFirst(ServerPlayer player, RaidState state, ZoneId zone, BooleanSupplier available) {
    openFrom(0, 1, player, state, zone, available);
  }

  private static void openFrom(int start, int direction, ServerPlayer player, RaidState state, ZoneId zone, BooleanSupplier available) {
    RaidPlayerView[] views = values();
    for (int i = 0; i < views.length; i++) {
      var view = views[Math.floorMod(start + i * direction, views.length)];
      if (!view.allowed(player)) continue;
      if (view == REWARDS) ShirokaiRaids.openPendingMenu(player);
      else RaidMenu.open(player, state, zone, view.metric != null,
          view.metric == null ? RaidArchive.Metric.PARTICIPATIONS : view.metric, 0, available);
      return;
    }
    player.sendSystemMessage(Component.literal("Você não tem acesso às consultas da raid."));
  }
}
