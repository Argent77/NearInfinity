// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.gui.bulkedit;

import java.awt.event.ActionListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.swing.JComponent;

import org.infinity.datatype.AbstractBitmap;
import org.infinity.datatype.DecNumber;
import org.infinity.datatype.Editable;
import org.infinity.datatype.EffectType;
import org.infinity.datatype.Flag;
import org.infinity.datatype.HexNumber;
import org.infinity.datatype.IsNumeric;
import org.infinity.datatype.IsTextual;
import org.infinity.datatype.ResourceRef;
import org.infinity.datatype.SectionCount;
import org.infinity.datatype.SectionOffset;
import org.infinity.datatype.TextString;
import org.infinity.datatype.UnsignDecNumber;
import org.infinity.datatype.UnsignHexNumber;
import org.infinity.gui.menu.BrowserMenuBar;
import org.infinity.resource.AbstractStruct;
import org.infinity.resource.StructEntry;
import org.infinity.resource.dlg.AbstractCode;
import org.infinity.util.Logger;
import org.infinity.util.Misc;

/**
 * Non-GUI logic of the "Bulk edit" feature. Groups the fields of several structures of the same type, validates the
 * values entered by the user, builds the planned changes and applies them to the structures.
 *
 * <p>
 * Fields are grouped by their position inside the structure (byte offset). Fields that share the same position but have
 * different names (e.g. the "parameter1" of effects, which is interpreted differently by each opcode) can only be
 * edited as raw numbers. Fields with the same name and datatype that provide their own editor (bitmaps, colors,
 * resources, flags) are edited with that same editor.
 */
public final class BulkEditModel {
  /** Describes how the value typed by the user is interpreted and stored. */
  public enum ValueKind {
    SIGNED("Signed number"), UNSIGNED("Unsigned number"), HEX("Hexadecimal number"), STRING("String"),
    RESREF("Resref");

    private final String label;

    private ValueKind(String label) {
      this.label = label;
    }

    /** Returns the human-readable name of this kind. */
    public String getLabel() {
      return label;
    }

    /** Returns {@code true} if the value is a number. */
    public boolean isNumeric() {
      return this == SIGNED || this == UNSIGNED || this == HEX;
    }
  }

  /** A planned change of a single field inside a single structure. */
  public static final class Change {
    private final AbstractStruct owner;
    private final StructEntry target;
    private final ValueKind kind;
    private final String resType;
    private final byte[] data;
    private final boolean inPlace;
    private final String ownerName;
    private final String fieldName;
    private final String oldText;
    private final String newText;

    private Change(AbstractStruct owner, StructEntry target, ValueKind kind, String resType, byte[] data,
        String newText) {
      this.owner = owner;
      this.target = target;
      this.kind = kind;
      this.resType = resType;
      this.data = data;
      this.inPlace = (kind == null) || canWriteInPlace(target, kind);
      this.ownerName = owner.getName();
      this.fieldName = target.getName();
      this.oldText = entryText(target);
      this.newText = newText;
    }

    public String getOwnerName() {
      return ownerName;
    }

    public String getFieldName() {
      return fieldName;
    }

    public String getOldText() {
      return oldText;
    }

    public String getNewText() {
      return newText;
    }
  }

  /** Represents one field (identified by its position in the structure) of the selected structures. */
  public static final class Field {
    private final String name;
    private final List<AbstractStruct> owners = new ArrayList<>();
    private final List<StructEntry> targets = new ArrayList<>();
    private final EnumSet<ValueKind> applicable;
    private final boolean homogeneous;
    private final boolean editorBased;
    private final int structCount;
    private ValueKind kind;
    private String resType;
    private boolean selected;
    private String input = "";
    private byte[] editorData;
    private String editorText;
    private byte[] snapshot;

    private Field(String name, int structCount, EnumSet<ValueKind> applicable, boolean homogeneous,
        boolean editorBased) {
      this.name = name;
      this.structCount = structCount;
      this.applicable = applicable;
      this.homogeneous = homogeneous;
      this.editorBased = editorBased;
    }

    /** Returns the name of the field (names of all instances, if they differ). */
    public String getName() {
      return name;
    }

    /** Returns {@code true} if all selected instances of this field have the same datatype. */
    public boolean isHomogeneous() {
      return homogeneous;
    }

    /** Returns {@code true} if the value is set with the datatype's own editor (bitmaps, colors, resources...). */
    public boolean isEditorBased() {
      return editorBased;
    }

    /** Returns the number of selected structures that contain this field. */
    public int getPresentCount() {
      return targets.size();
    }

    /** Returns the number of selected structures. */
    public int getStructCount() {
      return structCount;
    }

    /** Returns the kinds of raw value that can be used to edit this field, in declaration order. */
    public List<ValueKind> getApplicableKinds() {
      final List<ValueKind> retVal = new ArrayList<>();
      for (final ValueKind k : ValueKind.values()) {
        if (applicable.contains(k)) {
          retVal.add(k);
        }
      }
      return retVal;
    }

    public ValueKind getKind() {
      return kind;
    }

    public void setKind(ValueKind kind) {
      this.kind = kind;
    }

    public String getResType() {
      return resType;
    }

    public void setResType(String resType) {
      this.resType = resType;
    }

    public boolean isSelected() {
      return selected;
    }

    public void setSelected(boolean selected) {
      this.selected = selected;
    }

    public String getInput() {
      return input;
    }

    public void setInput(String input) {
      this.input = (input != null) ? input : "";
    }

    /** Returns the value set with the datatype editor, as displayed to the user. */
    public String getEditorText() {
      return editorText;
    }

    /** Returns {@code true} if a new value has been set for this field. */
    public boolean hasValue() {
      return editorBased ? editorData != null : kind != null;
    }

    /** Returns a textual description of the current kind, for display purposes. */
    public String getKindText() {
      if (editorBased) {
        return "Value editor";
      } else if (kind == null) {
        return "right-click to choose";
      } else if (kind == ValueKind.RESREF) {
        return "Resref" + (resType != null ? " (" + resType + ")" : "");
      }
      return kind.getLabel();
    }
  }

  private final AbstractStruct container;
  private final List<AbstractStruct> structs;
  private final List<Field> fields = new ArrayList<>();

  /**
   * Creates the bulk edit model for the specified structures.
   *
   * @param container The structure that contains all the selected structures.
   * @param structs   The selected structures. All must be of the same class.
   */
  public BulkEditModel(AbstractStruct container, List<AbstractStruct> structs) {
    this.container = container;
    this.structs = Collections.unmodifiableList(new ArrayList<>(structs));
    buildFields();
  }

  /**
   * Returns whether the specified selection can be bulk edited: at least two structures, all of the same class.
   *
   * @param selected The selected entries.
   * @return {@code true} if bulk edit is applicable.
   */
  public static boolean canBulkEdit(List<? extends StructEntry> selected) {
    if (selected == null || selected.size() < 2) {
      return false;
    }
    final Class<?> cls = selected.get(0).getClass();
    for (final StructEntry entry : selected) {
      if (!(entry instanceof AbstractStruct) || entry.getClass() != cls) {
        return false;
      }
    }
    return true;
  }

  public AbstractStruct getContainer() {
    return container;
  }

  public List<AbstractStruct> getStructs() {
    return structs;
  }

  public List<Field> getFields() {
    return Collections.unmodifiableList(fields);
  }

  /** Returns {@code true} if at least one field can be edited. */
  public boolean hasEditableFields() {
    return !fields.isEmpty();
  }

  /**
   * Returns a textual description of the old value(s) of the specified field.
   *
   * @param field The field.
   * @return The description. A single value if all instances match, otherwise the list of distinct values.
   */
  public String getOldValueText(Field field) {
    final List<String> distinct = new ArrayList<>();
    for (final StructEntry entry : field.targets) {
      final String text = entryText(entry);
      if (!distinct.contains(text)) {
        distinct.add(text);
      }
    }
    final StringBuilder sb = new StringBuilder();
    if (distinct.size() == 1) {
      sb.append(distinct.get(0));
    } else {
      sb.append(distinct.size()).append(" different values: ");
      for (int i = 0; i < distinct.size(); i++) {
        if (i > 0) {
          sb.append(", ");
        }
        sb.append(distinct.get(i));
      }
    }
    if (field.getPresentCount() < field.getStructCount()) {
      sb.append(" (present in ").append(field.getPresentCount()).append(" of ").append(field.getStructCount())
          .append(')');
    }
    String retVal = sb.toString();
    if (retVal.length() > 160) {
      retVal = retVal.substring(0, 157) + "...";
    }
    return retVal;
  }

  /**
   * Creates the datatype editor of an editor-based field. The editor works on the first selected structure; its state is
   * restored as soon as the editor is committed or cancelled.
   *
   * @param field    The field.
   * @param listener Receives {@link org.infinity.gui.StructViewer#UPDATE_VALUE} when the user commits the value.
   * @return The editor component.
   */
  public JComponent createEditor(Field field, ActionListener listener) {
    final StructEntry target = field.targets.get(0);
    field.snapshot = snapshotOf(target);
    return ((Editable) target).edit(listener);
  }

  /** Gives the editor the chance to position its selection on the current value. */
  public void selectEditor(Field field) {
    ((Editable) field.targets.get(0)).select();
  }

  /**
   * Commits the value shown in the editor of the field. The original state of the structure is restored afterwards, so
   * nothing is changed until {@link #apply(List)} is called.
   *
   * @param field The field.
   * @return {@code true} if a value has been selected in the editor.
   */
  public boolean commitEditor(Field field) {
    final StructEntry target = field.targets.get(0);
    try {
      if (!((Editable) target).updateValue(container)) {
        return false;
      }
      field.editorData = snapshotOf(target);
      field.editorText = entryText(target);
      return true;
    } catch (Exception e) {
      Logger.error(e);
      return false;
    } finally {
      cancelEditor(field);
    }
  }

  /** Restores the state of the first structure after the editor has been used. */
  public void cancelEditor(Field field) {
    if (field.snapshot != null) {
      try {
        field.targets.get(0).read(wrapLE(field.snapshot), 0);
      } catch (Exception e) {
        Logger.error(e);
      }
      field.snapshot = null;
    }
  }

  /**
   * Validates the values of all selected fields and builds the list of changes to apply.
   *
   * @return The list of planned changes. Never empty.
   * @throws IllegalArgumentException with a user-readable message if the input is not valid.
   */
  public List<Change> buildChanges() {
    final List<Change> changes = new ArrayList<>();
    for (final Field field : fields) {
      if (!field.isSelected()) {
        continue;
      }
      if (!field.hasValue()) {
        throw new IllegalArgumentException("Field \"" + field.getName() + "\": "
            + (field.isEditorBased() ? "set its value." : "choose how to edit it (right-click)."));
      }
      if (field.isEditorBased()) {
        for (int i = 0; i < field.targets.size(); i++) {
          final StructEntry target = field.targets.get(i);
          if (target.getSize() != field.editorData.length) {
            throw new IllegalArgumentException(field.owners.get(i).getName() + " / " + field.getName()
                + ": the value does not fit the field size.");
          }
          changes.add(new Change(field.owners.get(i), target, null, null, field.editorData, field.editorText));
        }
        continue;
      }
      final ValueKind kind = field.getKind();
      for (int i = 0; i < field.targets.size(); i++) {
        final StructEntry target = field.targets.get(i);
        final AbstractStruct owner = field.owners.get(i);
        if (!isApplicable(target, kind)) {
          throw new IllegalArgumentException(owner.getName() + " / " + field.getName() + ": the field cannot be edited as "
              + kind.getLabel() + ".");
        }
        // the resource type is only needed when the field has to be replaced by a new datatype
        if (kind == ValueKind.RESREF && !canWriteInPlace(target, kind)
            && (field.getResType() == null || field.getResType().isEmpty())) {
          throw new IllegalArgumentException("Field \"" + field.getName() + "\": choose the resource type.");
        }
        final byte[] data;
        try {
          data = encode(kind, field.getInput(), target.getSize(), field.getResType());
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException(owner.getName() + " / " + field.getName() + ": " + e.getMessage(), e);
        }
        changes.add(new Change(owner, target, kind, field.getResType(), data, formatNewValue(kind, data)));
      }
    }
    if (changes.isEmpty()) {
      throw new IllegalArgumentException("No field has been selected.");
    }
    return changes;
  }

  /**
   * Applies the specified changes to the structures.
   *
   * @param changes The changes returned by {@link #buildChanges()}.
   * @throws Exception if a change could not be applied.
   */
  public void apply(List<Change> changes) throws Exception {
    final List<AbstractStruct> touched = new ArrayList<>();
    for (final Change c : changes) {
      if (c.inPlace) {
        c.target.read(wrapLE(c.data), 0);
      } else {
        final StructEntry newEntry = createEntry(c.kind, c.data, c.fieldName, c.resType);
        newEntry.setOffset(c.target.getOffset());
        final int index = indexOfIdentity(c.owner.getFields(), c.target);
        if (index < 0) {
          throw new IllegalStateException("Field not found: " + c.ownerName + " / " + c.fieldName);
        }
        c.owner.setField(index, newEntry);
      }
      c.owner.setStructChanged(true);
      if (!touched.contains(c.owner)) {
        touched.add(c.owner);
      }
    }
    // only the affected rows are refreshed: a full table refresh would clear the selection in the structure viewer
    for (final AbstractStruct owner : touched) {
      owner.fireTableDataChanged();
      final int row = indexOfIdentity(container.getFields(), owner);
      if (row >= 0) {
        container.fireTableRowsUpdated(row, row);
      }
    }
  }

  /** Wraps raw field bytes as little-endian buffer, the byte order used by the datatypes. */
  private static ByteBuffer wrapLE(byte[] data) {
    return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
  }

  /**
   * Returns whether the value kind can be applied to the entry.
   *
   * @param entry The field instance.
   * @param kind  The kind to check.
   * @return {@code true} if the kind is applicable to the entry.
   */
  static boolean isApplicable(StructEntry entry, ValueKind kind) {
    if (!isEligible(entry)) {
      return false;
    }
    final int size = entry.getSize();
    switch (kind) {
      case SIGNED:
      case UNSIGNED:
      case HEX:
        return size == 1 || size == 2 || size == 4;
      case STRING:
        return entry instanceof IsTextual && !(entry instanceof IsNumeric) && size > 0;
      case RESREF:
        return size == 8;
      default:
        return false;
    }
  }

  /** Returns {@code true} if the entry is a field that can be edited in bulk. */
  private static boolean isEligible(StructEntry entry) {
    if (entry instanceof AbstractStruct || entry instanceof SectionCount || entry instanceof SectionOffset
        || entry instanceof AbstractCode || entry instanceof EffectType) {
      // nested structures and fields that determine the layout of the structure cannot be edited in bulk
      return false;
    }
    return entry instanceof IsNumeric || entry instanceof IsTextual;
  }

  /** Returns {@code true} if the value can be written directly into the existing entry without replacing it. */
  private static boolean canWriteInPlace(StructEntry entry, ValueKind kind) {
    switch (kind) {
      case SIGNED:
      case UNSIGNED:
      case HEX:
        return entry instanceof IsNumeric;
      case STRING:
        return entry instanceof IsTextual && !(entry instanceof IsNumeric);
      case RESREF:
        return entry instanceof ResourceRef;
      default:
        return false;
    }
  }

  /** Returns the default kind of a field whose instances all have the datatype of the specified entry. */
  private static ValueKind defaultKind(StructEntry entry) {
    if (entry instanceof ResourceRef) {
      return ValueKind.RESREF;
    } else if (entry instanceof UnsignHexNumber || entry instanceof HexNumber) {
      return ValueKind.HEX;
    } else if (entry instanceof UnsignDecNumber || entry instanceof AbstractBitmap<?> || entry instanceof Flag) {
      return ValueKind.UNSIGNED;
    } else if (entry instanceof IsNumeric) {
      return ValueKind.SIGNED;
    } else if (entry instanceof IsTextual) {
      return ValueKind.STRING;
    }
    return null;
  }

  /**
   * Groups the fields of all selected structures by their byte offset inside the structure (and occurrence, in case a
   * structure contains more fields at the same offset). Fields are listed in the order they appear in the first
   * structure.
   */
  private void buildFields() {
    final Map<String, List<StructEntry>> groupEntries = new LinkedHashMap<>();
    final Map<String, List<AbstractStruct>> groupOwners = new LinkedHashMap<>();

    for (final AbstractStruct struct : structs) {
      final Map<Integer, Integer> occurrences = new HashMap<>();
      for (final StructEntry entry : struct.getFields()) {
        if (entry instanceof AbstractStruct) {
          continue;
        }
        final int relOffset = entry.getOffset() - struct.getOffset();
        final int occ = occurrences.merge(relOffset, 1, Integer::sum) - 1;
        final String key = relOffset + "#" + occ;
        if (!groupEntries.containsKey(key)) {
          groupEntries.put(key, new ArrayList<StructEntry>());
          groupOwners.put(key, new ArrayList<AbstractStruct>());
        }
        groupEntries.get(key).add(entry);
        groupOwners.get(key).add(struct);
      }
    }

    for (final String key : groupEntries.keySet()) {
      final List<StructEntry> entries = groupEntries.get(key);
      final StructEntry first = entries.get(0);

      boolean homogeneous = true;
      boolean sameName = true;
      boolean sameSize = true;
      final Set<String> names = new LinkedHashSet<>();
      final EnumSet<ValueKind> kinds = EnumSet.allOf(ValueKind.class);
      for (final StructEntry entry : entries) {
        homogeneous &= (entry.getClass() == first.getClass());
        sameName &= entry.getName().equals(first.getName());
        sameSize &= (entry.getSize() == first.getSize());
        names.add(entry.getName());
        kinds.removeIf(k -> !isApplicable(entry, k));
      }
      if (!sameName) {
        // shared position with different meanings: only raw numbers are meaningful
        kinds.removeIf(k -> !k.isNumeric());
      }

      final boolean editorBased = homogeneous && sameName && sameSize && isEligible(first)
          && (first instanceof Editable);
      if (editorBased) {
        kinds.clear();
      } else if (kinds.isEmpty()) {
        // not editable in bulk (e.g. raw binary data)
        continue;
      }

      final Field field = new Field(String.join(" / ", names), structs.size(), kinds, homogeneous, editorBased);
      field.owners.addAll(groupOwners.get(key));
      field.targets.addAll(entries);
      if (!editorBased) {
        // a raw field always has a type, so that its input control is always available (right-click to change it)
        ValueKind def = homogeneous ? defaultKind(first) : null;
        if (def == null || !kinds.contains(def)) {
          def = kinds.iterator().next();
        }
        field.setKind(def);
      }
      fields.add(field);
    }
  }

  /** Encodes the user input into the raw bytes of a field of the specified size. */
  private static byte[] encode(ValueKind kind, String text, int size, String resType) {
    final byte[] data = new byte[size];
    if (kind.isNumeric()) {
      final long value = parseNumber(kind, text);
      final int bits = 8 * size;
      final long min, max;
      if (kind == ValueKind.SIGNED) {
        min = -(1L << (bits - 1));
        max = (1L << (bits - 1)) - 1;
      } else {
        min = 0;
        max = (1L << bits) - 1;
      }
      if (value < min || value > max) {
        throw new IllegalArgumentException("value " + text.trim() + " is out of range [" + min + ", " + max + "].");
      }
      for (int i = 0; i < size; i++) {
        data[i] = (byte) (value >>> (8 * i));
      }
    } else if (kind == ValueKind.STRING) {
      final byte[] raw = text.getBytes(getCharset());
      if (raw.length > size) {
        throw new IllegalArgumentException("text is too long (maximum " + size + " bytes).");
      }
      System.arraycopy(raw, 0, data, 0, raw.length);
    } else {
      final String resname = text.trim().toUpperCase(Locale.ENGLISH);
      if (resname.length() > size) {
        throw new IllegalArgumentException("resource name is too long (maximum " + size + " characters).");
      }
      if (!resname.isEmpty() && !resname.matches("[A-Z0-9_~#\\-]+")) {
        throw new IllegalArgumentException("resource name contains invalid characters.");
      }
      final byte[] raw = resname.getBytes(getCharset());
      System.arraycopy(raw, 0, data, 0, raw.length);
    }
    return data;
  }

  private static long parseNumber(ValueKind kind, String text) {
    String s = (text == null) ? "" : text.trim();
    if (s.isEmpty()) {
      throw new IllegalArgumentException("a value is required.");
    }
    try {
      if (kind == ValueKind.HEX) {
        if (s.startsWith("0x") || s.startsWith("0X")) {
          s = s.substring(2);
        } else if (s.startsWith("$")) {
          s = s.substring(1);
        }
        return Long.parseLong(s, 16);
      }
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("\"" + text.trim() + "\" is not a valid "
          + (kind == ValueKind.HEX ? "hexadecimal" : "decimal") + " number.", e);
    }
  }

  private static String formatNewValue(ValueKind kind, byte[] data) {
    if (kind.isNumeric()) {
      long value = 0;
      for (int i = 0; i < data.length; i++) {
        value |= (data[i] & 0xffL) << (8 * i);
      }
      if (kind == ValueKind.HEX) {
        return "0x" + Long.toHexString(value).toUpperCase(Locale.ENGLISH);
      } else if (kind == ValueKind.SIGNED && data.length > 0) {
        final int bits = 8 * data.length;
        if ((value & (1L << (bits - 1))) != 0) {
          value -= (1L << bits);
        }
      }
      return Long.toString(value);
    }
    final int len = data.length;
    int end = 0;
    while (end < len && data[end] != 0) {
      end++;
    }
    return new String(data, 0, end, getCharset());
  }

  private static byte[] snapshotOf(StructEntry entry) {
    final ByteArrayOutputStream bos = new ByteArrayOutputStream();
    try {
      entry.write(bos);
    } catch (IOException e) {
      Logger.error(e);
    }
    return bos.toByteArray();
  }

  private static Charset getCharset() {
    return Misc.getCharsetFrom(BrowserMenuBar.getInstance().getOptions().getSelectedCharset());
  }

  private static String entryText(StructEntry entry) {
    final String text = entry.toString();
    return (text == null) ? "" : text;
  }

  /** Creates a new field instance of the specified kind, to replace a field of a different datatype. */
  private static StructEntry createEntry(ValueKind kind, byte[] data, String name, String resType) {
    final ByteBuffer bb = wrapLE(data);
    switch (kind) {
      case SIGNED:
        return new DecNumber(bb, 0, data.length, name);
      case UNSIGNED:
        return new UnsignDecNumber(bb, 0, data.length, name);
      case HEX:
        return new UnsignHexNumber(bb, 0, data.length, name);
      case STRING:
        return new TextString(bb, 0, data.length, name);
      case RESREF:
        return new ResourceRef(bb, 0, name, resType);
      default:
        throw new IllegalArgumentException("Unsupported kind: " + kind);
    }
  }

  private static int indexOfIdentity(List<StructEntry> list, StructEntry entry) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i) == entry) {
        return i;
      }
    }
    return -1;
  }
}
