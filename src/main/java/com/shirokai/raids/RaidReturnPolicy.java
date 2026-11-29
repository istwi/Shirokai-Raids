package com.shirokai.raids;

final class RaidReturnPolicy {
  RaidReturnPolicy() {}

  static boolean due(
      boolean hasReturn,
      boolean reconnect,
      boolean sameActiveRaid,
      boolean victoryAnimation,
      boolean captureSession,
      boolean captureGrant) {
    return hasReturn
        && (reconnect || !sameActiveRaid && !victoryAnimation && !captureSession && !captureGrant);
  }
}
