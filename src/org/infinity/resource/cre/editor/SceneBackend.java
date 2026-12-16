// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

/**
 * Service interface for the component that renders a creature together with its weapon(s) in a single scene. It keeps
 * the editor independent of the concrete rendering technology.
 */
public interface SceneBackend {
  /** Returns the display name of the backend. */
  String getName();

  /** Returns whether the backend can be used in the current environment. */
  boolean isAvailable();
}
