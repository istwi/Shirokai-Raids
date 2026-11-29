package com.shirokai.raids;


final class RaidCommands {
  private RaidCommands() {}

  static boolean allowedDuringRaid(String command) {
    if (RaidEvents.allowedEventCommand(command)) {
      return true;
    }
    return command.strip().matches("raid(?: +(sair|menu))?");
  }
}
