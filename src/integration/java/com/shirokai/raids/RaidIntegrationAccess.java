package com.shirokai.raids;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;

final class RaidIntegrationAccess {
  private RaidIntegrationAccess() {}

  static Object field(Object owner, String name) throws ReflectiveOperationException {
    return accessibleField(owner, name).get(owner);
  }

  static void field(Object owner, String name, Object value) throws ReflectiveOperationException {
    accessibleField(owner, name).set(owner, value);
  }

  private static Field accessibleField(Object owner, String name) throws NoSuchFieldException {
    Field field = owner.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  static Object invoke(Object owner, String name, Class<?>[] types, Object... args)
      throws ReflectiveOperationException {
    var method = owner.getClass().getDeclaredMethod(name, types);
    method.setAccessible(true);
    try {
      return method.invoke(owner, args);
    } catch (InvocationTargetException error) {
      if (error.getCause() instanceof RuntimeException runtime) throw runtime;
      throw error;
    }
  }
}
