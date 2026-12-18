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
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import org.infinity.gui.ChildFrame;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.AnimationInfo;
import org.infinity.resource.cre.editor.AnimationExporter;
import org.infinity.resource.cre.editor.AnimationPack;
import org.infinity.resource.cre.editor.EditorSupport;
import org.infinity.resource.cre.editor.WeaponCategory;
import org.infinity.resource.cre.editor.WeaponOverlayLayout;

/**
 * Creature animation editor window. It installs bundled weapon animations, which reuse the creature art of an existing
 * animation slot, as new animation slots, and lists the animation slots of the open game together with the weapon
 * overlay resources that the game engine requests for them.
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
    slotPanel.add(new JScrollPane(overlayInfo), BorderLayout.SOUTH);
    final JTabbedPane tabs = new JTabbedPane();
    tabs.addTab("New animation", createAnimationPanel());
    tabs.addTab("Existing animations", slotPanel);
    panel.add(tabs, BorderLayout.CENTER);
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

  /** Creates the panel for installing a bundled animation as a new animation slot. */
  private JPanel createAnimationPanel() {
    final List<AnimationPack> packs = new ArrayList<>();
    String error = null;
    try {
      packs.addAll(AnimationPack.loadAll());
    } catch (IOException e) {
      error = e.getMessage();
    }
    final DefaultListModel<AnimationPack> packModel = new DefaultListModel<>();
    packs.forEach(packModel::addElement);
    final JList<AnimationPack> packList = new JList<>(packModel);
    packList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    packList.setVisibleRowCount(3);

    final boolean supported = EditorSupport.isSupported();
    final JTextField idField = new JTextField("", 8);
    final JTextField prefixField = new JTextField(AnimationExporter.DEFAULT_PREFIX, 3);
    final JTextArea info = new JTextArea(12, 40);
    info.setEditable(false);
    info.setLineWrap(true);
    info.setWrapStyleWord(true);
    final JButton installButton = new JButton("Install animation...");
    installButton.setEnabled(false);
    final String loadError = error;

    final Runnable update = () -> {
      installButton.setEnabled(false);
      final AnimationPack pack = packList.getSelectedValue();
      if (loadError != null) {
        info.setText("The bundled animations could not be loaded: " + loadError);
      } else if (!supported) {
        info.setText("The open game is not supported.");
      } else if (pack == null) {
        info.setText("Select an animation. It reuses the creature art of an existing animation slot of the open game"
            + " and adds weapons that slot does not have. It is installed as a new animation slot with its own"
            + " resources, no existing animation of the game is changed.\n\nThe first two characters of the"
            + " resource names are reserved for your unique modder prefix. Replace the default '"
            + AnimationExporter.DEFAULT_PREFIX + "'.");
      } else {
        info.setText(describe(pack, idField.getText(), prefixField.getText(), installButton));
      }
      info.setCaretPosition(0);
    };
    packList.addListSelectionListener(e -> {
      if (!e.getValueIsAdjusting()) {
        final AnimationPack selected = packList.getSelectedValue();
        if (selected != null && supported) {
          final int freeId = EditorSupport.findFreeSlot(AnimationExporter.getFirstId(selected),
              AnimationExporter.getLastId(selected));
          idField.setText(freeId >= 0 ? String.format("0x%04X", freeId) : "");
        }
        update.run();
      }
    });
    final DocumentListener listener = new DocumentListener() {
      @Override
      public void insertUpdate(DocumentEvent e) {
        update.run();
      }

      @Override
      public void removeUpdate(DocumentEvent e) {
        update.run();
      }

      @Override
      public void changedUpdate(DocumentEvent e) {
        update.run();
      }
    };
    idField.getDocument().addDocumentListener(listener);
    prefixField.getDocument().addDocumentListener(listener);
    installButton.addActionListener(e -> install(packList.getSelectedValue(), idField.getText(),
        prefixField.getText(), update));
    update.run();

    final JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    form.add(new JLabel("Animation id:"));
    form.add(idField);
    form.add(new JLabel("Modder prefix:"));
    form.add(prefixField);
    form.add(installButton);
    final JPanel retVal = new JPanel(new BorderLayout(0, 4));
    retVal.add(new JScrollPane(packList), BorderLayout.NORTH);
    final JPanel south = new JPanel(new BorderLayout(0, 4));
    south.add(form, BorderLayout.NORTH);
    south.add(new JScrollPane(info), BorderLayout.CENTER);
    retVal.add(south, BorderLayout.CENTER);
    return retVal;
  }

  /** Returns the description of an installation, and enables the button if it can be done. */
  private static String describe(AnimationPack pack, String idText, String prefix, JButton installButton) {
    final StringBuilder sb = new StringBuilder();
    sb.append(pack.getName()).append(String.format("\nBase animation: 0x%04X\nWeapons: ", pack.getBaseId()));
    pack.getWeapons().forEach(w -> sb.append(w.getDefinition().getName()).append(" (item animation code ")
        .append(w.getCode()).append(")  "));
    sb.append("\n\nThe first two characters of the resource names are reserved for your unique modder prefix.\n\n");
    final int id;
    try {
      id = Integer.decode(idText.trim());
    } catch (NumberFormatException e) {
      return sb.append(String.format("The animation id must be a number, e.g. 0x%04X.",
          AnimationExporter.getFirstId(pack))).toString();
    }
    final List<Path> folders = Profile.getOverrideFolders(false);
    if (folders.isEmpty()) {
      return sb.append("The game has no override folder.").toString();
    }
    final AnimationExporter.Plan plan = AnimationExporter.plan(pack, id, prefix, folders.get(0));
    if (!plan.getErrors().isEmpty()) {
      sb.append("The animation cannot be installed:\n- ").append(String.join("\n- ", plan.getErrors()));
    } else {
      sb.append(String.format("Slot 0x%04X, creature %s. Files written to %s:\n", id, plan.getResref(),
          folders.get(0)));
      plan.getFiles().forEach(f -> sb.append("  ").append(f).append('\n'));
      installButton.setEnabled(true);
    }
    return sb.toString();
  }

  /** Asks for confirmation and installs the animation into the override folder. */
  private void install(AnimationPack pack, String idText, String prefix, Runnable update) {
    try {
      final int id = Integer.decode(idText.trim());
      final Path folder = Profile.getOverrideFolders(false).get(0);
      final AnimationExporter.Plan plan = AnimationExporter.plan(pack, id, prefix, folder);
      if (!plan.getErrors().isEmpty()) {
        JOptionPane.showMessageDialog(this, "The animation cannot be installed:\n- "
            + String.join("\n- ", plan.getErrors()), "Creature Animation Editor", JOptionPane.ERROR_MESSAGE);
        return;
      }
      if (JOptionPane.showConfirmDialog(this, String.format("Install '%s' as animation 0x%04X (%s) in %s?",
          pack.getName(), id, plan.getResref(), folder), "Creature Animation Editor", JOptionPane.OK_CANCEL_OPTION,
          JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) {
        return;
      }
      AnimationExporter.execute(plan, folder);
      JOptionPane.showMessageDialog(this, String.format("The animation has been installed. Set the animation of a"
          + " creature to 0x%04X to use it.", id), "Creature Animation Editor", JOptionPane.INFORMATION_MESSAGE);
      update.run();
    } catch (Exception e) {
      JOptionPane.showMessageDialog(this, "The animation could not be installed: " + e.getMessage(),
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
