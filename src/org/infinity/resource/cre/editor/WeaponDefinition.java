// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.Objects;

/** Immutable description of a weapon that can be attached to a creature animation. */
public final class WeaponDefinition {
  private final String id;
  private final String name;
  private final WeaponCategory category;
  private final WieldStyle style;

  /**
   * Creates a new weapon definition.
   *
   * @param id       unique, non-empty identifier of the weapon.
   * @param name     non-empty display name.
   * @param category weapon category.
   * @param style    default wield style.
   * @throws IllegalArgumentException if {@code id} or {@code name} is empty.
   * @throws NullPointerException     if any argument is {@code null}.
   */
  public WeaponDefinition(String id, String name, WeaponCategory category, WieldStyle style) {
    this.id = requireNonEmpty(id, "id");
    this.name = requireNonEmpty(name, "name");
    this.category = Objects.requireNonNull(category, "category");
    this.style = Objects.requireNonNull(style, "style");
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public WeaponCategory getCategory() {
    return category;
  }

  public WieldStyle getStyle() {
    return style;
  }

  private static String requireNonEmpty(String s, String label) {
    if (Objects.requireNonNull(s, label).trim().isEmpty()) {
      throw new IllegalArgumentException(label + " must not be empty");
    }
    return s;
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, name, category, style);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof WeaponDefinition)) {
      return false;
    }
    final WeaponDefinition other = (WeaponDefinition) obj;
    return id.equals(other.id) && name.equals(other.name) && category == other.category && style == other.style;
  }

  @Override
  public String toString() {
    return name + " (" + category + ", " + style + ")";
  }
}
