// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.gui.converter.creanim;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;

import org.infinity.gui.ChildFrame;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.resource.cre.decoder.util.AnimationInfo;
import org.infinity.resource.cre.editor.EditorSupport;
import org.infinity.resource.cre.editor.SceneBackend;
import org.infinity.resource.cre.editor.WeaponCategory;

/**
 * Creature animation editor window. It currently reports the editor availability for the open game and the supported
 * feature set. Scene rendering is not available yet.
 */
public class CreatureAnimationEditor extends ChildFrame {
  /** Renderer implementations registered with the editor. Empty until a backend is available. */
  private final List<SceneBackend> backends = new ArrayList<>();

  public CreatureAnimationEditor() {
    super("Creature Animation Editor", true);
    init();
  }

  private void init() {
    setIconImage(Icons.ICON_APPLICATION_16.getIcon().getImage());

    final Profile.Game game = Profile.getGame();
    final String families = EditorSupport.getAnimationFamilies().stream()
        .map(AnimationInfo.Type::getSectionName).collect(Collectors.joining(", "));
    final String categories = Arrays.stream(WeaponCategory.values()).map(WeaponCategory::getTitle)
        .collect(Collectors.joining(", "));
    final boolean hasBackend = backends.stream().anyMatch(SceneBackend::isAvailable);

    final StringBuilder sb = new StringBuilder("<html><body style='width: 380px'>");
    sb.append("<p><b>Game:</b> ").append(game != null ? game.getTitle() : "None").append(" (")
        .append(EditorSupport.isSupported(game) ? "supported" : "not supported").append(")</p>");
    sb.append("<p><b>Animation families:</b> ").append(families).append("</p>");
    sb.append("<p><b>Weapon categories:</b> ").append(categories).append("</p>");
    sb.append("<p><b>Status:</b> ")
        .append(hasBackend ? "Scene backend available." : "No scene backend is available yet.").append("</p>");
    sb.append("</body></html>");

    final JPanel panel = new JPanel(new BorderLayout());
    panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
    panel.add(new JLabel(sb.toString()), BorderLayout.CENTER);
    setLayout(new BorderLayout());
    add(panel, BorderLayout.CENTER);

    pack();
    setMinimumSize(new Dimension(getPreferredSize()));
    setLocationRelativeTo(getParent());
    setVisible(true);
  }
}
