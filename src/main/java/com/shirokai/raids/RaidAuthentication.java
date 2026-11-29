package com.shirokai.raids;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

final class RaidAuthentication {
  RaidAuthentication() {}

  static boolean ready(ServerPlayer player) {
    if (!FabricLoader.getInstance().isModLoaded("easyauth")) {
      return true;
    }
    try {
      Class<?> api = Class.forName("xyz.nikitacartes.easyauth.interfaces.PlayerAuth");
      return api.isInstance(player)
          && Boolean.TRUE.equals(
              api.getMethod("easyAuth$isAuthenticated", new Class[0])
                  .invoke((Object) player, new Object[0]));
    } catch (LinkageError | ReflectiveOperationException error) {
      return false;
    }
  }

  static <S> boolean command(CommandDispatcher<S> dispatcher, String input, List<String> roots) {
    String text = input.strip();
    if (text.startsWith("/")) {
      text = text.substring(1);
    }
    if (text.isEmpty() || text.indexOf(10) >= 0 || text.indexOf(13) >= 0) {
      return false;
    }
    String name = text.split("\\s+", 2)[0];
    Set seen = Collections.newSetFromMap(new IdentityHashMap());
    for (CommandNode node = dispatcher.getRoot().getChild(name);
        node != null && seen.add(node) && seen.size() <= 16 && !node.isFork();
        node = node.getRedirect()) {
      for (String root : roots) {
        if (node != dispatcher.getRoot().getChild(root)) continue;
        return true;
      }
    }
    return false;
  }
}
