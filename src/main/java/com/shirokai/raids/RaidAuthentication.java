package com.shirokai.raids;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

final class RaidAuthentication {
  RaidAuthentication() {}

  static boolean ready(ServerPlayer player) {
    if (!FabricLoader.getInstance().isModLoaded("easyauth")) {
      return true;
    }
    try {
      Method check = EasyAuthApi.CHECK;
      return check != null && check.getDeclaringClass().isInstance(player)
          && Boolean.TRUE.equals(check.invoke(player));
    } catch (LinkageError | ReflectiveOperationException error) {
      return false;
    }
  }

  private static final class EasyAuthApi {
    private static final Method CHECK = findCheck();

    private static Method findCheck() {
      for (String name : List.of(
          "xyz.nikitacartes.easyauth.interfaces.PlayerAuth",
          "xyz.nikitacartes.easyauth.utils.PlayerAuth")) {
        try {
          return Class.forName(name).getMethod("easyAuth$isAuthenticated");
        } catch (ClassNotFoundException unavailable) {
          // The interface moved between EasyAuth releases for Minecraft 1.21.1.
        } catch (LinkageError | NoSuchMethodException incompatible) {
          LoggerFactory.getLogger("shirokai_raids")
              .warn("Não foi possível consultar a autenticação no EasyAuth", incompatible);
          return null;
        }
      }
      LoggerFactory.getLogger("shirokai_raids").warn("Interface PlayerAuth do EasyAuth não encontrada");
      return null;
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
