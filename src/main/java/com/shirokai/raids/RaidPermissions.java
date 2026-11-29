package com.shirokai.raids;

import net.fabricmc.loader.api.FabricLoader;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.util.Tristate;
import net.minecraft.commands.CommandSourceStack;

final class RaidPermissions {
  private RaidPermissions() {}

  static boolean check(CommandSourceStack source, String node, boolean fallback) {
    if (!source.isPlayer()) {
      return source.hasPermission(2);
    }
    if (!FabricLoader.getInstance().isModLoaded("luckperms")) {
      return fallback;
    }
    return RaidPermissions.query(source, node, fallback);
  }

  private static boolean query(CommandSourceStack source, String node, boolean fallback) {
    try {
      LuckPerms api = LuckPermsProvider.get();
      User user = api.getUserManager().getUser(source.getPlayer().getUUID());
      if (user == null) {
        return false;
      }
      Tristate result = user.getCachedData().getPermissionData().checkPermission(node);
      return result.asBoolean() || result == Tristate.UNDEFINED && fallback;
    } catch (IllegalStateException e) {
      return false;
    }
  }
}
