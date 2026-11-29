package com.shirokai.raids.api;

import com.shirokai.raids.ShirokaiRaids;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

public final class RaidRecoveryApi {
  private RaidRecoveryApi() {}

  public static String onLogin(Object player) {
    String string;
    if (player instanceof ServerPlayer) {
      ServerPlayer p = (ServerPlayer) player;
      string = ShirokaiRaids.recoverReturn(p, true);
    } else {
      string = "NONE";
    }
    return string;
  }

  public static String onLogin(UUID player) {
    return ShirokaiRaids.recoverReturn(player, true);
  }

  public static String recover(UUID player) {
    return ShirokaiRaids.recoverReturn(player, false);
  }

  public static boolean pending(UUID player) {
    return ShirokaiRaids.returnPending(player);
  }

  public static boolean authenticationCommand(UUID player, String command) {
    return ShirokaiRaids.recoveryAuthentication(player, command);
  }
}
