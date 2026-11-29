package com.shirokai.raids;

import com.shirokai.raids.core.RaidRewardManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

public final class RaidLootRoller {
  private RaidLootRoller() {}

  public static List<Drop> roll(
      RaidConfig.Rewards table, double contribution, RandomGenerator random) {
    int count;
    table.validate();
    if (!Double.isFinite(contribution)
        || contribution <= 0.0
        || contribution < table.minimumContribution) {
      return List.of();
    }
    if (contribution > 1.0) {
      throw new IllegalArgumentException("Contribuição acima de 100%");
    }
    RaidConfig.RewardTier tier = null;
    if (table.tiers != null) {
      for (RaidConfig.RewardTier candidate : table.tiers) {
        if (!(contribution >= candidate.minimumContribution)) continue;
        tier = candidate;
      }
    }
    int rolls =
        tier == null
            ? RaidRewardManager.rolls(contribution, table.minimumContribution)
            : table.rollsPerPlayer;
    ArrayList<Drop> drops = new ArrayList<Drop>();
    int remaining = table.maximumItems;
    for (int i = 0; i < rolls && remaining > 0; remaining -= count, ++i) {
      String rarity = "legacy";
      List<RaidConfig.Reward> pool = table.items;
      if (tier != null) {
        List<Map.Entry<String, Integer>> chances =
            tier.rarityChances.entrySet().stream()
                .filter(e -> (Integer) e.getValue() > 0)
                .sorted(Map.Entry.comparingByKey())
                .toList();
        rarity =
            (String)
                chances
                    .get(
                        RaidRewardManager.select(
                            chances.stream().map(Map.Entry::getValue).toList(), random))
                    .getKey();
        pool = table.itemPools.get(rarity);
      }
      RaidConfig.Reward item =
          pool.get(RaidRewardManager.select(pool.stream().map(e -> e.weight).toList(), random));
      count = Math.min(remaining, random.nextInt(item.maximum - item.minimum + 1) + item.minimum);
      drops.add(new Drop(item.item, count, tier == null ? "legacy" : tier.id, rarity));
    }
    return List.copyOf(drops);
  }

  public record Drop(String item, int count, String tier, String rarity) {}
}
