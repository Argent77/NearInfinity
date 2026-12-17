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
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;

import org.infinity.gui.ChildFrame;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.AnimationInfo;
import org.infinity.resource.cre.editor.EditorSupport;
import org.infinity.resource.cre.editor.SceneBackend;
import org.infinity.resource.cre.editor.WeaponOverlayLayout;
import org.infinity.resource.cre.editor.WeaponCategory;

/**
 * Creature animation editor window. It currently reports the editor availability for the open game and the supported
 * feature set. Scene rendering is not available yet.
 */
public class CreatureAnimationEditor extends ChildFrame {
  /** A weapon-capable animation slot as shown in the slot list. */
  private static final class Slot {
    private final int id;
    private final String resref;

    private Slot(int id, String resref) {
      this.id = id;
      this.resref = resref;
    }

    @Override
    public String toString() {
      return String.format("0x%04X  %s", id, resref);
    }
  }

  /** Renderer implementations registered with the editor. Empty until a backend is available. */
  private final List<SceneBackend> backends = new ArrayList<>();

  /** Background search for weapon-capable slots. Cancelled when the window is closed. */
  private SwingWorker<Void, Slot> slotWorker;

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

    final DefaultListModel<Slot> slotModel = new DefaultListModel<>();
    final JList<Slot> slotList = new JList<>(slotModel);
    slotList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    slotList.setVisibleRowCount(8);
    final JTextArea overlayInfo = new JTextArea(8, 40);
    overlayInfo.setEditable(false);
    overlayInfo.setText(describeOverlays(null));
    slotList.addListSelectionListener(e -> {
      if (!e.getValueIsAdjusting()) {
        overlayInfo.setText(describeOverlays(slotList.getSelectedValue()));
        overlayInfo.setCaretPosition(0);
      }
    });
    final JLabel slotLabel = new JLabel("Weapon-capable animation slots: searching...");
    final JPanel slotPanel = new JPanel(new BorderLayout(0, 4));
    slotPanel.add(slotLabel, BorderLayout.NORTH);
    slotPanel.add(new JScrollPane(slotList), BorderLayout.CENTER);
    slotPanel.add(new JScrollPane(overlayInfo), BorderLayout.SOUTH);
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
  private void startSlotSearch(DefaultListModel<Slot> model, JLabel label) {
    final SwingWorker<Void, Slot> worker = new SwingWorker<Void, Slot>() {
      @Override
      protected Void doInBackground() throws Exception {
        for (final int id : EditorSupport.findCandidateAnimations()) {
          if (isCancelled()) {
            break;
          }
          if (EditorSupport.isWeaponCapable(id)) {
            publish(new Slot(id, SpriteDecoder.importSprite(id).getAnimationResref()));
          }
        }
        return null;
      }

      @Override
      protected void process(List<Slot> chunks) {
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

  /** Returns a description of the weapon overlay BAMs that the engine requests for the specified slot. */
  private static String describeOverlays(Slot slot) {
    if (slot == null) {
      return "Select a slot to see the weapon overlay BAMs the game engine requests for it.";
    }
    final StringBuilder sb = new StringBuilder();
    try {
      final SpriteDecoder decoder = SpriteDecoder.importSprite(slot.id);
      if (!WeaponOverlayLayout.isSupported(decoder)) {
        return "Overlay requirements are not available yet for this animation family.";
      }
      for (final String code : WeaponOverlayLayout.getWeaponCodes(decoder)) {
        sb.append("Item animation code ").append(code).append(":\n");
        for (final WeaponOverlayLayout.Overlay overlay : WeaponOverlayLayout.resolve(decoder, code)) {
          final int[] counts = overlay.getBaseCycleFrameCounts();
          sb.append("  ").append(overlay.getOverlayResource()).append(" - ").append(counts.length).append(" cycles, ")
              .append(Arrays.stream(counts).sum()).append(" cycle frame entries, matching ")
              .append(overlay.getBaseResource());
          sb.append(ResourceFactory.resourceExists(overlay.getOverlayResource()) ? " (exists)" : " (missing)")
              .append('\n');
        }
      }
    } catch (Exception e) {
      return "Overlay requirements could not be determined: " + e.getMessage();
    }
    return sb.toString();
  }

  @Override
  protected boolean windowClosing(boolean forced) throws Exception {
    if (slotWorker != null) {
      slotWorker.cancel(true);
    }
    return super.windowClosing(forced);
  }
}
