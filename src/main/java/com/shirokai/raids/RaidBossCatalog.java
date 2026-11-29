package com.shirokai.raids;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;

final class RaidBossCatalog {
  private RaidBossCatalog() {}

  static Map<String, RaidConfig.Boss> load(Path directory) throws IOException {
    return RaidBossCatalog.load(directory, false);
  }

  static Map<String, RaidConfig.Boss> load(Path directory, boolean allowEmpty) throws IOException {
    TreeMap<String, RaidConfig.Boss> bosses = new TreeMap<String, RaidConfig.Boss>();
    try (Stream<Path> paths = Files.list(directory); ) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
        RaidConfig.Boss boss = JsonFiles.read(path, RaidConfig.Boss.class);
        boss.name = boss.name == null ? null : boss.name.replace(" — World Boss", " — Raid");
        boss.validate();
        if (bosses.putIfAbsent(boss.id, boss) == null) continue;
        throw new IOException("ID de boss duplicado: " + boss.id);
      }
    }
    if (bosses.isEmpty() && !allowEmpty) {
      throw new IOException("Cadastre pelo menos um boss");
    }
    return Collections.unmodifiableMap(bosses);
  }

  static String randomId(Map<String, RaidConfig.Boss> bosses, RandomGenerator random) {
    if (bosses.isEmpty()) {
      throw new IllegalArgumentException("Lista de bosses vazia");
    }
    ArrayList<String> ids = new ArrayList<String>(bosses.keySet());
    return ids.get(random.nextInt(ids.size()));
  }
}
