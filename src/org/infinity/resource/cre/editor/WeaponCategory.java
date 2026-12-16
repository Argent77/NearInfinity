// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.Objects;

/** Weapon categories that the creature animation editor is intended to support. */
public enum WeaponCategory {
  SCYTHE("Scythe"),
  SICKLE("Sickle"),
  KAMA("Kama"),
  KUKRI("Kukri"),
  SLING("Sling"),
  AXE("Axe"),
  SWORD("Sword"),
  SPEAR("Spear"),
  PIKE("Pike"),
  POLEARM("Polearm"),
  CROSSBOW("Crossbow"),
  FLAIL("Flail"),
  MORNING_STAR("Morning star"),
  MACE("Mace"),
  ;

  private final String title;

  WeaponCategory(String title) {
    this.title = Objects.requireNonNull(title);
  }

  /** Returns the human-readable category name. */
  public String getTitle() {
    return title;
  }

  @Override
  public String toString() {
    return title;
  }
}
