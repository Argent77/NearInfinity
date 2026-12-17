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
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingWorker;

import org.infinity.gui.ChildFrame;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.resource.cre.decoder.SpriteDecoder;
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

  /** Background search for weapon-capable slots. Cancelled when the window is closed. */
  private SwingWorker<Void, String> slotWorker;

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
    panel.add(new JLabel(sb.toString()), BorderLayout.NORTH);

    final DefaultListModel<String> slotModel = new DefaultListModel<>();
    final JList<String> slotList = new JList<>(slotModel);
    slotList.setVisibleRowCount(8);
    final JLabel slotLabel = new JLabel("Weapon-capable animation slots: searching...");
    final JPanel slotPanel = new JPanel(new BorderLayout(0, 4));
    slotPanel.add(slotLabel, BorderLayout.NORTH);
    slotPanel.add(new JScrollPane(slotList), BorderLayout.CENTER);
    panel.add(slotPanel, BorderLayout.CENTER);
    if (EditorSupport.isSupported(game)) {
      startSlotSearch(slotModel, slotLabel);
    } else {
      slotLabel.setText("Weapon-capable animation slots: none");
    }
    setLayout(new BorderLayout());
    add(panel, BorderLayout.CENTER);

    pack();
    setMinimumSize(new Dimension(getPreferredSize()));
    setLocationRelativeTo(getParent());
    setVisible(true);
  }

  /** Collects the weapon-capable animation slots of the open game in the background. */
  private void startSlotSearch(DefaultListModel<String> model, JLabel label) {
    final SwingWorker<Void, String> worker = new SwingWorker<Void, String>() {
      @Override
      protected Void doInBackground() throws Exception {
        for (final int id : EditorSupport.findCandidateAnimations()) {
          if (isCancelled()) {
            break;
          }
          if (EditorSupport.isWeaponCapable(id)) {
            publish(String.format("0x%04X  %s", id, SpriteDecoder.importSprite(id).getAnimationResref()));
          }
        }
        return null;
      }

      @Override
      protected void process(List<String> chunks) {
        chunks.forEach(model::addElement);
      }

      @Override
      protected void done() {
        label.setText(isCancelled() ? "Weapon-capable animation slots: search cancelled"
            : "Weapon-capable animation slots: " + model.getSize());
      }
    };
    slotWorker = worker;
    worker.execute();
  }

  @Override
  protected boolean windowClosing(boolean forced) throws Exception {
    if (slotWorker != null) {
      slotWorker.cancel(true);
    }
    return super.windowClosing(forced);
  }
}
