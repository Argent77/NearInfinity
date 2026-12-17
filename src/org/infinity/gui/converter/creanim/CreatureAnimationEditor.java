// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.gui.converter.creanim;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;

import org.infinity.gui.ChildFrame;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.AnimationInfo;
import org.infinity.resource.cre.editor.EditorSupport;
import org.infinity.resource.cre.editor.WeaponCategory;
import org.infinity.resource.cre.editor.WeaponExporter;
import org.infinity.resource.cre.editor.WeaponOverlayLayout;
import org.infinity.resource.cre.editor.WeaponSpriteSet;

/**
 * Creature animation editor window. It reports the editor availability for the open game and the supported feature
 * set, lists the weapon-capable animation slots, and installs the bundled pre-rendered weapons into them.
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

    final StringBuilder sb = new StringBuilder("<html><body style='width: 380px'>");
    sb.append("<p><b>Game:</b> ").append(game != null ? game.getTitle() : "None").append(" (")
        .append(EditorSupport.isSupported(game) ? "supported" : "not supported").append(")</p>");
    sb.append("<p><b>Animation families:</b> ").append(families).append("</p>");
    sb.append("<p><b>Weapon categories:</b> ").append(categories).append("</p>");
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
    final JPanel southPanel = new JPanel(new BorderLayout(0, 4));
    southPanel.add(new JScrollPane(overlayInfo), BorderLayout.CENTER);
    southPanel.add(createWeaponPanel(slotList), BorderLayout.SOUTH);
    slotPanel.add(southPanel, BorderLayout.SOUTH);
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

  /** Creates the panel for installing a bundled weapon into the selected slot. */
  private JPanel createWeaponPanel(JList<Slot> slotList) {
    final List<WeaponSpriteSet> weapons = new ArrayList<>();
    String error = null;
    try {
      weapons.addAll(WeaponSpriteSet.loadAll());
    } catch (IOException e) {
      error = e.getMessage();
    }
    final String loadError = error;
    final JComboBox<WeaponSpriteSet> weaponBox = new JComboBox<>();
    final JTextField codeField = new JTextField(3);
    final JLabel prefixLabel = new JLabel(" ");
    final JButton exportButton = new JButton("Install weapon...");
    final JLabel info = new JLabel(loadError != null ? "Weapons could not be loaded: " + loadError : " ");

    final Runnable update = () -> {
      final Slot slot = slotList.getSelectedValue();
      weaponBox.removeAllItems();
      prefixLabel.setText(" ");
      if (slot != null) {
        try {
          final SpriteDecoder decoder = SpriteDecoder.importSprite(slot.id);
          weapons.stream().filter(w -> w.getAnimationId() == slot.id && WeaponExporter.isCompatible(decoder, w))
              .forEach(weaponBox::addItem);
        } catch (Exception e) {
          // slot cannot be inspected: no weapon is offered
        }
      }
      if (weaponBox.getItemCount() > 0) {
        final WeaponSpriteSet w = (WeaponSpriteSet) weaponBox.getSelectedItem();
        codeField.setText(w.getSuggestedCode());
        try {
          final String[] codes = WeaponExporter.getSlotPrefixes(SpriteDecoder.importSprite(slot.id));
          prefixLabel.setText("replaces prefix " + (w.getPrefixIndex() + 1) + " ("
              + (codes[w.getPrefixIndex()].isEmpty() ? "none" : codes[w.getPrefixIndex()]) + ")");
        } catch (Exception e) {
          // slot cannot be inspected; the export is checked again when it is started
        }
      }
      exportButton.setEnabled(weaponBox.getItemCount() > 0);
      if (loadError == null) {
        info.setText(slot == null ? "Select a slot to see its available weapons."
            : weaponBox.getItemCount() > 0 ? " " : "No weapon is available for this slot.");
      }
    };
    slotList.addListSelectionListener(e -> {
      if (!e.getValueIsAdjusting()) {
        update.run();
      }
    });
    exportButton.addActionListener(e -> installWeapon(slotList.getSelectedValue(),
        (WeaponSpriteSet) weaponBox.getSelectedItem(), codeField.getText()));
    exportButton.setEnabled(false);

    final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    row.add(new JLabel("Weapon:"));
    row.add(weaponBox);
    row.add(new JLabel("Item animation code:"));
    row.add(codeField);
    row.add(prefixLabel);
    row.add(exportButton);
    final JPanel retVal = new JPanel(new BorderLayout(0, 2));
    retVal.add(row, BorderLayout.CENTER);
    retVal.add(info, BorderLayout.SOUTH);
    return retVal;
  }

  /** Checks the installation of a weapon, asks for confirmation and writes the files to the override folder. */
  private void installWeapon(Slot slot, WeaponSpriteSet weapon, String code) {
    if (slot == null || weapon == null) {
      return;
    }
    try {
      final SpriteDecoder decoder = SpriteDecoder.importSprite(slot.id);
      final List<Path> folders = Profile.getOverrideFolders(false);
      if (folders.isEmpty()) {
        JOptionPane.showMessageDialog(this, "The game has no override folder.", "Creature Animation Editor",
            JOptionPane.ERROR_MESSAGE);
        return;
      }
      final WeaponExporter.Plan plan = WeaponExporter.plan(decoder, weapon, code, folders.get(0));
      if (!plan.getErrors().isEmpty()) {
        JOptionPane.showMessageDialog(this, "The weapon cannot be installed:\n- "
            + String.join("\n- ", plan.getErrors()), "Creature Animation Editor", JOptionPane.ERROR_MESSAGE);
        return;
      }
      final String[] codes = WeaponExporter.getSlotPrefixes(decoder);
      final StringBuilder sb = new StringBuilder();
      sb.append("Install '").append(weapon.getDefinition().getName()).append("' in slot ")
          .append(String.format("0x%04X", slot.id)).append(" with item animation code ").append(plan.getCode())
          .append("?\n\nFiles written to ").append(folders.get(0)).append(":\n");
      plan.getFiles().forEach(f -> sb.append("  ").append(f).append('\n'));
      sb.append("\nThe code replaces the weapon prefix '").append(codes[plan.getReplacedPrefix()])
          .append("' of the slot. Items with that animation code no longer show a weapon in this slot.\n");
      if (!plan.getOverwrittenFiles().isEmpty()) {
        sb.append("\nExisting override files that are replaced:\n");
        plan.getOverwrittenFiles().forEach(f -> sb.append("  ").append(f).append('\n'));
      }
      if (JOptionPane.showConfirmDialog(this, sb.toString(), "Creature Animation Editor",
          JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) {
        return;
      }
      WeaponExporter.execute(plan, folders.get(0));
      JOptionPane.showMessageDialog(this, "The weapon has been installed. Set the animation of the item to '"
          + plan.getCode() + "' to make the creature use it.", "Creature Animation Editor",
          JOptionPane.INFORMATION_MESSAGE);
    } catch (Exception e) {
      JOptionPane.showMessageDialog(this, "The weapon could not be installed: " + e.getMessage(),
          "Creature Animation Editor", JOptionPane.ERROR_MESSAGE);
    }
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
