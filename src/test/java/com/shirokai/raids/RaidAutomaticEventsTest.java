package com.shirokai.raids;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class RaidAutomaticEventsTest {
  @Test
  void onePercentMeansOneOutOfHundredNotOnePerPreset() {
    var c = new RaidAutomaticEvents.Config();
    assertEquals(1, c.chancePercent);
    assertFalse(
        RaidAutomaticEvents.succeeds(
            1,
            new Random() {
              public double nextDouble() {
                return .01;
              }
            }));
    assertTrue(
        RaidAutomaticEvents.succeeds(
            1,
            new Random() {
              public double nextDouble() {
                return .00999;
              }
            }));
  }

  @Test
  void fixedProbabilityDoesNotEscalateAfterFailures() {
    var c = new RaidAutomaticEvents.Config();
    for (int i = 0; i < 10000; i++)
      assertFalse(
          RaidAutomaticEvents.succeeds(
              c.chancePercent,
              new Random() {
                public double nextDouble() {
                  return .02;
                }
              }));
    assertEquals(1, c.chancePercent);
  }

  @Test
  void zeroAndOneHundredRespectConfiguration() {
    assertFalse(RaidAutomaticEvents.succeeds(0, new Random(1)));
    for (int i = 0; i < 100; i++) assertTrue(RaidAutomaticEvents.succeeds(100, new Random(i)));
  }

  @Test
  void onlyEnabledRulesParticipate() {
    var c = new RaidAutomaticEvents.Config();
    c.events.values().forEach(r -> r.enabled = false);
    c.events.get("shiny").enabled = true;
    for (int i = 0; i < 100; i++)
      assertEquals("shiny", RaidAutomaticEvents.choose(c.events, new Random(i)));
  }

  @Test
  void emptyListIsAnExplicitNoEvent() {
    var c = new RaidAutomaticEvents.Config();
    c.events.clear();
    c.validate();
    assertNull(RaidAutomaticEvents.choose(c.events, new Random(1)));
  }

  @Test
  void weightsChooseWithinPoolWithoutChangingOverallChance() {
    var c = new RaidAutomaticEvents.Config();
    c.events.keySet().removeIf(k -> !k.equals("shiny") && !k.equals("ivs"));
    c.events.get("shiny").weight = 1;
    c.events.get("ivs").weight = 3;
    var counts = new HashMap<String, Integer>();
    var random = new Random(20);
    for (int i = 0; i < 10000; i++)
      counts.merge(RaidAutomaticEvents.choose(c.events, random), 1, Integer::sum);
    assertTrue(counts.get("ivs") > 7000 && counts.get("ivs") < 8000);
    assertEquals(1, c.chancePercent);
  }

  @Test
  void valuesAndBoundsAreValidated() {
    var c = new RaidAutomaticEvents.Config();
    c.chancePercent = Double.NaN;
    assertThrows(IllegalArgumentException.class, c::validate);
    c.chancePercent = 1;
    c.events.get("ivs").value = 3.5;
    assertThrows(IllegalArgumentException.class, c::validate);
    c.events.get("ivs").value = 3d;
    c.events.get("elemental").types = List.of("fogo");
    c.validate();
  }

  @Test
  void eventParametersHaveNoExtraRewardsOrPermissions() {
    var c = new RaidAutomaticEvents.Config();
    var shiny = RaidAutomaticEvents.plan("shiny", c.events.get("shiny"), 1);
    assertEquals(.1, shiny.shiny);
    assertEquals(1, shiny.drop);
    var duo = RaidAutomaticEvents.plan("dupla", c.events.get("dupla"), 3);
    assertTrue(duo.duo);
    assertEquals("", duo.rarity);
    assertEquals("", duo.secondRarity);
  }

  @Test
  void pendingOpportunityHasDurableSnapshot() {
    var state = new RaidEventState();
    state.automatic.pendingRaid = UUID.randomUUID().toString();
    state.automatic.pendingAt = 200;
    state.automatic.snapshot = new RaidAutomaticEvents.Config();
    var restored = JsonFiles.copy(state, RaidEventState.class);
    restored.validate();
    assertEquals(1, restored.automatic.snapshot.chancePercent);
    assertEquals(state.automatic.pendingRaid, restored.automatic.pendingRaid);
  }

  @Test
  void cancellingDoesNotIncreaseProbability() {
    var state = new RaidAutomaticEvents.State();
    state.pendingRaid = UUID.randomUUID().toString();
    state.pendingAt = 1;
    state.snapshot = new RaidAutomaticEvents.Config();
    String id = state.pendingRaid;
    RaidAutomaticEvents.cancelPending(state);
    state.validate();
    assertEquals("", state.pendingRaid);
    assertEquals(id, state.lastProcessedRaid);
    assertNull(state.snapshot);
  }
}
