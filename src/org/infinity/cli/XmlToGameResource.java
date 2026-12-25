// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.infinity.AppOption;
import org.infinity.datatype.Flag;
import org.infinity.gui.menu.BrowserMenuBar;
import org.infinity.resource.AbstractStruct;
import org.infinity.resource.Closeable;
import org.infinity.resource.Profile;
import org.infinity.resource.Resource;
import org.infinity.resource.ResourceFactory;
import org.infinity.resource.StructEntry;
import org.infinity.resource.key.FileResourceEntry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Converts an XML document written by {@link PrintGameObjectsToXml} back into a binary game resource.
 * <p>
 * Every leaf element of the XML document carries the {@code offset} and {@code size} of the field it represents in the
 * binary resource. Numeric, flag, bitmap and StringRef fields carry the raw value in a {@code value} attribute. Resource
 * references and textual fields carry their text, and unknown data carries a space-separated list of hexadecimal bytes
 * followed by {@code h}. The bytes are rebuilt from these values, so editing a {@code value} attribute or text changes the
 * corresponding binary field.
 * </p>
 * <p>
 * Input JSON keys:
 * </p>
 * <ul>
 * <li>{@code input} (required): path of the XML file. Relative paths are resolved against the JSON file's folder.</li>
 * <li>{@code output} (required): path of the binary resource file to write.</li>
 * <li>{@code overwrite} (optional, default {@code false}): whether an existing output file may be replaced.</li>
 * <li>{@code conversions} (optional, replaces {@code input} and {@code output}): array of objects with {@code input},
 * {@code output} and optional {@code overwrite} keys. All entries are converted in one run; failures are collected and
 * reported together. The other keys apply to all entries.</li>
 * <li>{@code game} (optional): path of the game's {@code chitin.key}. If given, the bit names of flags are checked
 * against the game's flag definitions.</li>
 * <li>{@code weidu} (optional, required with {@code game}): path of the WeiDU executable.</li>
 * <li>{@code skipFlagChecks} (optional): array of entries for which the flag checks are skipped. An entry is either a
 * hexadecimal flag value such as {@code 0x0000006E}, or the end of a field path such as {@code Flags}.</li>
 * </ul>
 * <p>
 * Flags are always checked for consistency: the {@code value} attribute must equal the bits listed by the child
 * elements, and each bit number must be valid for the field size.
 * </p>
 */
public final class XmlToGameResource implements CommandLineTool {
  /** Matches the hexadecimal byte list written for unknown data, e.g. {@code 00 ff 1a h}. */
  private static final Pattern HEX_BYTES = Pattern.compile("^(?:[0-9a-fA-F]{1,2} )*h$");
  /** Text that represents an empty resource reference. */
  private static final String NONE = "None";
  /** Matches a resource name that ends with a three-character extension, e.g. {@code BARDSONG.SPL}. */
  private static final Pattern EXTENSION = Pattern.compile("^.+\\.[A-Za-z0-9]{3}$");

  @Override
  public void run(String fileName) throws Exception {
    JSONObject config = new JSONObject(new String(Files.readAllBytes(Paths.get(fileName)), StandardCharsets.UTF_8));
    Path workingDirectory = Paths.get(fileName).toAbsolutePath().getParent();
    if (workingDirectory == null) {
      workingDirectory = Paths.get("").toAbsolutePath();
    }

    JSONArray batch = config.optJSONArray("conversions");
    if (batch == null) {
      convert(config, workingDirectory, resolvePath(workingDirectory, config.optString("input", "")),
          resolvePath(workingDirectory, config.optString("output", "")), config.optBoolean("overwrite", false));
      return;
    }

    // Batch mode: every entry is converted, failures are collected and reported together at the end.
    if (batch.length() == 0) {
      throw new IOException("The 'conversions' array must contain at least one entry.");
    }
    final boolean defaultOverwrite = config.optBoolean("overwrite", false);
    final List<String> failures = new ArrayList<>();
    for (int i = 0; i < batch.length(); i++) {
      final JSONObject item = batch.optJSONObject(i);
      if (item == null) {
        failures.add(String.format("conversions[%d]: entry is not a JSON object", i));
        continue;
      }
      try {
        convert(config, workingDirectory, resolvePath(workingDirectory, item.optString("input", "")),
            resolvePath(workingDirectory, item.optString("output", "")),
            item.optBoolean("overwrite", defaultOverwrite));
      } catch (Exception e) {
        failures.add(String.format("conversions[%d] (%s): %s", i, item.optString("input", ""), e.getMessage()));
      }
    }
    System.out.println(String.format("Converted %d of %d files", batch.length() - failures.size(), batch.length()));
    if (!failures.isEmpty()) {
      throw new IOException(String.format("%d of %d conversions failed:%n%s", failures.size(), batch.length(),
          String.join("\n", failures)));
    }
  }

  /** Converts one XML file to one binary resource, using the settings shared by the whole input JSON document. */
  private static void convert(JSONObject config, Path workingDirectory, Path inputPath, Path outputPath,
      boolean overwrite) throws Exception {

    if (!Files.isRegularFile(inputPath)) {
      throw new IOException("The 'input' path must point to an existing XML file: " + inputPath);
    }
    if (Files.isDirectory(outputPath)) {
      throw new IOException("The 'output' path is a folder: " + outputPath);
    }
    if (Files.exists(outputPath) && !overwrite) {
      throw new IOException("Output file already exists (set 'overwrite' to true to replace it): " + outputPath);
    }

    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(false);
    Document document = factory.newDocumentBuilder().parse(inputPath.toFile());

    final Set<String> skipFlagChecks = readSkipList(config.optJSONArray("skipFlagChecks"));
    final String rootTag = document.getDocumentElement().getTagName();
    List<Leaf> leaves = new ArrayList<>();
    collectLeaves(document.getDocumentElement(), rootTag, leaves);
    List<Leaf> flags = new ArrayList<>();
    for (Leaf leaf : leaves) {
      if (hasBitChild(leaf.element) && !isSkipped(leaf, skipFlagChecks)) {
        validateFlagValue(leaf);
        flags.add(leaf);
      }
    }
    byte[] data = buildBinary(leaves);
    if (rootTag.endsWith("_SPL")) {
      validateSpl(document.getDocumentElement(), leaves, data.length);
    }

    // Bit names are checked against the game data, which requires the game to be loaded.
    final String gameName = config.optString("game", "");
    if (!gameName.isEmpty()) {
      final Path gamePath = resolvePath(workingDirectory, gameName);
      final Path weiduPath = resolvePath(workingDirectory, config.optString("weidu", ""));
      validateFlagNames(gamePath, weiduPath, rootTag, data, flags);
    }

    Path parent = outputPath.toAbsolutePath().getParent();
    if (parent != null && !Files.isDirectory(parent)) {
      Files.createDirectories(parent);
    }
    Files.write(outputPath, data);
  }

  /** A field of the XML document that corresponds to a range of bytes in the binary resource. */
  private static final class Leaf {
    final String path;
    final long offset;
    final int size;
    final Element element;

    Leaf(String path, long offset, int size, Element element) {
      this.path = path;
      this.offset = offset;
      this.size = size;
      this.element = element;
    }
  }

  /**
   * Collects all descendants of {@code parent} that carry an {@code offset} attribute and no child with an {@code offset}
   * attribute. Structure containers are traversed; their child fields become leaves.
   */
  private static void collectLeaves(Element parent, String parentPath, List<Leaf> leaves) throws IOException {
    NodeList children = parent.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node node = children.item(i);
      if (!(node instanceof Element)) {
        continue;
      }
      Element child = (Element) node;
      if (!child.hasAttribute("offset")) {
        continue;
      }
      String path = parentPath + "/" + child.getTagName()
          + (child.hasAttribute("id") ? "[" + child.getAttribute("id") + "]" : "");
      if (hasOffsetChild(child)) {
        collectLeaves(child, path, leaves);
      } else {
        leaves.add(new Leaf(path, parseOffset(child, path), parseSize(child, path), child));
      }
    }
  }

  private static boolean hasOffsetChild(Element element) {
    NodeList children = element.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node node = children.item(i);
      if (node instanceof Element && ((Element) node).hasAttribute("offset")) {
        return true;
      }
    }
    return false;
  }

  private static long parseOffset(Element element, String path) throws IOException {
    try {
      long offset = Long.decode(element.getAttribute("offset"));
      if (offset < 0) {
        throw new NumberFormatException("negative");
      }
      return offset;
    } catch (NumberFormatException e) {
      throw new IOException("Invalid offset attribute '" + element.getAttribute("offset") + "' for field " + path);
    }
  }

  private static int parseSize(Element element, String path) throws IOException {
    if (!element.hasAttribute("size")) {
      throw new IOException("Missing size attribute for field " + path);
    }
    try {
      int size = Integer.parseInt(element.getAttribute("size").trim());
      if (size < 0) {
        throw new NumberFormatException("negative");
      }
      return size;
    } catch (NumberFormatException e) {
      throw new IOException("Invalid size attribute '" + element.getAttribute("size") + "' for field " + path);
    }
  }

  private static byte[] buildBinary(List<Leaf> leaves) throws IOException {
    long length = 0;
    for (Leaf leaf : leaves) {
      length = Math.max(length, leaf.offset + leaf.size);
    }
    if (length > Integer.MAX_VALUE) {
      throw new IOException("The resource described by the XML is too large: " + length + " bytes");
    }

    final Map<Leaf, byte[]> encoded = new HashMap<>();
    for (Leaf leaf : leaves) {
      encoded.put(leaf, encodeLeaf(leaf));
    }

    // Overlapping fields are allowed only when they are identical, e.g. an ability effect that is also listed as a
    // global effect. Otherwise every byte would have more than one source.
    List<Leaf> sorted = new ArrayList<>(leaves);
    sorted.sort(Comparator.comparingLong(leaf -> leaf.offset));
    Leaf previous = null;
    for (Leaf leaf : sorted) {
      if (leaf.size == 0) {
        continue;
      }
      if (previous != null && leaf.offset < previous.offset + previous.size) {
        final boolean identical = previous.offset == leaf.offset && previous.size == leaf.size
            && Arrays.equals(encoded.get(previous), encoded.get(leaf));
        if (!identical) {
          throw new IOException(String.format(
              "Field %s at offset 0x%X, size %d, overlaps field %s at offset 0x%X, size %d", leaf.path, leaf.offset,
              leaf.size, previous.path, previous.offset, previous.size));
        }
        continue;
      }
      previous = leaf;
    }

    byte[] data = new byte[(int) length];
    for (Leaf leaf : leaves) {
      System.arraycopy(encoded.get(leaf), 0, data, (int) leaf.offset, leaf.size);
    }
    return data;
  }

  /** Returns exactly {@code leaf.size} bytes that represent the leaf's value. */
  private static byte[] encodeLeaf(Leaf leaf) throws IOException {
    final Element element = leaf.element;
    if (element.hasAttribute("value")) {
      return encodeNumeric(leaf);
    }
    final String text = element.getTextContent();
    if (text.startsWith("ILLEGAL:")) {
      throw new IOException(String.format(
          "Field %s at offset 0x%X contains characters that cannot be represented in binary form", leaf.path,
          leaf.offset));
    }
    if (HEX_BYTES.matcher(text).matches()) {
      byte[] hex = encodeHexBytes(text);
      if (hex.length == leaf.size) {
        return hex;
      }
    }
    String stored = text;
    // An empty resource reference is exported as "None" and is stored as zero bytes.
    if (NONE.equals(stored)) {
      return new byte[leaf.size];
    }
    // Resource references are exported with their extension (e.g. BARDSONG.SPL), but binary fields hold the name only.
    // The extension is dropped when the name does not fit into the field.
    if (stored.length() > leaf.size && EXTENSION.matcher(stored).matches()) {
      stored = stored.substring(0, stored.lastIndexOf('.'));
    }
    byte[] bytes = stored.getBytes(StandardCharsets.ISO_8859_1);
    if (bytes.length > leaf.size) {
      throw new IOException(String.format("Text of field %s at offset 0x%X is %d bytes, but its size is %d", leaf.path,
          leaf.offset, bytes.length, leaf.size));
    }
    byte[] result = new byte[leaf.size];
    System.arraycopy(bytes, 0, result, 0, bytes.length);
    return result;
  }

  private static byte[] encodeNumeric(Leaf leaf) throws IOException {
    final String value = leaf.element.getAttribute("value").trim();
    final String digits = value.startsWith("0x") || value.startsWith("0X") ? value.substring(2) : value;
    final long v;
    try {
      v = Long.parseUnsignedLong(digits, 16);
    } catch (NumberFormatException e) {
      throw new IOException(String.format("Invalid value '%s' for field %s at offset 0x%X", value, leaf.path,
          leaf.offset));
    }
    if (leaf.size < 8) {
      // The value must fit into the field, either as unsigned or as signed (two's complement) number.
      final long limit = 1L << (8 * leaf.size);
      final boolean fits = (v >= 0 && v < limit) || (v < 0 && v >= -(limit >> 1));
      if (!fits) {
        throw new IOException(String.format("Value %s does not fit into field %s at offset 0x%X, size %d", value,
            leaf.path, leaf.offset, leaf.size));
      }
    }
    byte[] result = new byte[leaf.size];
    for (int i = 0; i < leaf.size; i++) {
      result[i] = i < 8 ? (byte) (v >>> (8 * i)) : (byte) (v < 0 ? 0xff : 0);
    }
    return result;
  }

  private static byte[] encodeHexBytes(String text) {
    final String[] parts = text.substring(0, text.length() - 1).trim().split(" ");
    final byte[] result = new byte[parts.length];
    int count = 0;
    for (String part : parts) {
      if (!part.isEmpty()) {
        result[count++] = (byte) Integer.parseInt(part, 16);
      }
    }
    final byte[] trimmed = new byte[count];
    System.arraycopy(result, 0, trimmed, 0, count);
    return trimmed;
  }

  /** Size of one effect entry in SPL and ITM effect tables. */
  private static final int SPL_EFFECT_SIZE = 48;
  /** Offsets of the SPL header fields that describe the ability and effect tables. */
  private static final long SPL_OFFSET_ABILITIES = 0x64;
  private static final long SPL_NUM_ABILITIES = 0x68;
  private static final long SPL_OFFSET_EFFECTS = 0x6A;
  private static final long SPL_NUM_GLOBAL_EFFECTS = 0x70;
  /** Offsets of the effect count and first effect index relative to the start of an ability entry. */
  private static final int ABILITY_NUM_EFFECTS = 30;
  private static final int ABILITY_FIRST_EFFECT_INDEX = 32;

  /**
   * Checks the structure of an SPL resource: the header ability count must match the abilities present, the effects
   * table must lie inside the resource, and each ability's effect list must be inside the table and match the count in
   * its header. All problems are collected and reported with their field names and offsets.
   */
  private static void validateSpl(Element root, List<Leaf> leaves, int dataLength) throws IOException {
    final Map<Long, Leaf> header = new HashMap<>();
    for (Leaf leaf : leaves) {
      if (leaf.element.getParentNode() == root) {
        header.put(leaf.offset, leaf);
      }
    }
    final Leaf abilCountLeaf = header.get(SPL_NUM_ABILITIES);
    final Leaf effOffsetLeaf = header.get(SPL_OFFSET_EFFECTS);
    final Leaf effCountLeaf = header.get(SPL_NUM_GLOBAL_EFFECTS);
    if (header.get(SPL_OFFSET_ABILITIES) == null || abilCountLeaf == null || effOffsetLeaf == null
        || effCountLeaf == null) {
      throw new IOException("The SPL header fields at offsets 0x64, 0x68, 0x6A and 0x70 must be present");
    }
    final long abilCount = tryParseValue(abilCountLeaf.element.getAttribute("value"));
    final long effTable = tryParseValue(effOffsetLeaf.element.getAttribute("value"));
    final long effCount = tryParseValue(effCountLeaf.element.getAttribute("value"));

    final List<String> errors = new ArrayList<>();
    final List<Element> abilities = childElements(root, "Spell_ability");
    if (abilities.size() != abilCount) {
      errors.add(String.format("Field %s at offset 0x%X: header ability count is %d, but %d Spell_ability entries are"
          + " present", abilCountLeaf.path, abilCountLeaf.offset, abilCount, abilities.size()));
    }
    if (effTable + effCount * SPL_EFFECT_SIZE > dataLength) {
      errors.add(String.format("Field %s at offset 0x%X: effects table of %d entries at offset 0x%X exceeds the"
          + " resource size of %d bytes", effOffsetLeaf.path, effOffsetLeaf.offset, effCount, effTable, dataLength));
    }

    for (int i = 0; i < abilities.size(); i++) {
      final Element ability = abilities.get(i);
      final String path = String.format("%s[%d]", root.getTagName() + "/Spell_ability", i);
      final long abilOffset = Long.decode(ability.getAttribute("offset"));
      final Leaf countLeaf = leafAt(leaves, ability, abilOffset + ABILITY_NUM_EFFECTS);
      final Leaf firstLeaf = leafAt(leaves, ability, abilOffset + ABILITY_FIRST_EFFECT_INDEX);
      if (countLeaf == null || firstLeaf == null) {
        errors.add(String.format("%s at offset 0x%X: effect count and first effect index are not present", path,
            abilOffset));
        continue;
      }
      final long declared = tryParseValue(countLeaf.element.getAttribute("value"));
      final long first = tryParseValue(firstLeaf.element.getAttribute("value"));
      final List<Element> effects = childElements(ability, "Effect");
      if (effects.size() != declared) {
        errors.add(String.format("Field %s at offset 0x%X: header effect count is %d, but %d Effect entries are listed"
            + " (flattened or incomplete effect list)", countLeaf.path, countLeaf.offset, declared, effects.size()));
      }
      // Ability effects are indexed into the effects table, which extends to the end of the resource.
      if (effTable + (first + declared) * SPL_EFFECT_SIZE > dataLength) {
        errors.add(String.format("Field %s at offset 0x%X: effect range %d..%d lies outside the resource size of %d"
            + " bytes", firstLeaf.path, firstLeaf.offset, first, first + declared - 1, dataLength));
      }
      if (!effects.isEmpty() && first >= 0) {
        final long expected = effTable + first * SPL_EFFECT_SIZE;
        final long actual = Long.decode(effects.get(0).getAttribute("offset"));
        if (actual != expected) {
          errors.add(String.format("%s: first Effect is at offset 0x%X, but effect index %d of the table is at 0x%X",
              path, actual, first, expected));
        }
      }
      for (Element effect : effects) {
        final long offset = Long.decode(effect.getAttribute("offset"));
        if (offset < effTable || offset + SPL_EFFECT_SIZE > dataLength) {
          errors.add(String.format("%s: Effect at offset 0x%X is outside the effects table at 0x%X and the resource"
              + " size of %d bytes", path, offset, effTable, dataLength));
        }
      }
    }
    if (!errors.isEmpty()) {
      throw new IOException(String.join("\n", errors));
    }
  }

  private static List<Element> childElements(Element parent, String tag) {
    final List<Element> result = new ArrayList<>();
    final NodeList children = parent.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      final Node node = children.item(i);
      if (node instanceof Element && tag.equals(((Element) node).getTagName())) {
        result.add((Element) node);
      }
    }
    return result;
  }

  /** Returns the leaf that is a direct child of {@code parent} and starts at {@code offset}, or {@code null}. */
  private static Leaf leafAt(List<Leaf> leaves, Element parent, long offset) {
    for (Leaf leaf : leaves) {
      if (leaf.element.getParentNode() == parent && leaf.offset == offset) {
        return leaf;
      }
    }
    return null;
  }

  /** Returns the non-empty entries of the {@code skipFlagChecks} array. */
  private static Set<String> readSkipList(JSONArray array) {
    final Set<String> result = new HashSet<>();
    if (array != null) {
      for (int i = 0; i < array.length(); i++) {
        final String entry = array.optString(i, "").trim();
        if (!entry.isEmpty()) {
          result.add(entry);
        }
      }
    }
    return result;
  }

  /**
   * Returns {@code true} if the flag checks of the leaf must be skipped. An entry matches when it equals the leaf's
   * {@code value} attribute (hexadecimal, case-insensitive) or when it equals the end of the leaf's field path.
   */
  private static boolean isSkipped(Leaf leaf, Set<String> skip) {
    if (skip.isEmpty()) {
      return false;
    }
    final long value = leaf.element.hasAttribute("value") ? tryParseValue(leaf.element.getAttribute("value")) : 0;
    for (String entry : skip) {
      if (leaf.path.equals(entry) || leaf.path.endsWith("/" + entry)) {
        return true;
      }
      if (leaf.element.hasAttribute("value") && value == tryParseValue(entry)) {
        return true;
      }
    }
    return false;
  }

  /** Parses a hexadecimal value with an optional {@code 0x} prefix, or returns {@code Long.MIN_VALUE} on failure. */
  private static long tryParseValue(String text) {
    final String s = text.trim();
    final String digits = s.startsWith("0x") || s.startsWith("0X") ? s.substring(2) : s;
    try {
      return Long.parseUnsignedLong(digits, 16);
    } catch (NumberFormatException e) {
      return Long.MIN_VALUE;
    }
  }

  private static List<Element> bitChildren(Element element) {
    final List<Element> result = new ArrayList<>();
    final NodeList children = element.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      final Node node = children.item(i);
      if (node instanceof Element && ((Element) node).hasAttribute("bit")) {
        result.add((Element) node);
      }
    }
    return result;
  }

  private static boolean hasBitChild(Element element) {
    return !bitChildren(element).isEmpty();
  }

  /**
   * Checks that the {@code value} attribute of a flag equals the bits listed by its child elements, and that every bit
   * number is valid for the field size.
   */
  private static void validateFlagValue(Leaf leaf) throws IOException {
    final String text = leaf.element.getAttribute("value");
    final long value = tryParseValue(text);
    if (value == Long.MIN_VALUE || !leaf.element.hasAttribute("value")) {
      throw new IOException(String.format("Invalid value '%s' for flag %s at offset 0x%X", text, leaf.path,
          leaf.offset));
    }
    final int bitCount = Math.min(64, 8 * leaf.size);
    long expected = 0;
    final Set<Integer> seen = new HashSet<>();
    for (Element bitElement : bitChildren(leaf.element)) {
      final int bit;
      try {
        bit = Integer.parseInt(bitElement.getAttribute("bit").trim());
      } catch (NumberFormatException e) {
        throw new IOException(String.format("Invalid bit attribute '%s' for flag %s at offset 0x%X",
            bitElement.getAttribute("bit"), leaf.path, leaf.offset));
      }
      if (bit < 0 || bit >= bitCount) {
        throw new IOException(String.format("Bit %d of flag %s at offset 0x%X is outside its size of %d bytes", bit,
            leaf.path, leaf.offset, leaf.size));
      }
      if (!seen.add(bit)) {
        throw new IOException(String.format("Bit %d is listed more than once in flag %s at offset 0x%X", bit,
            leaf.path, leaf.offset));
      }
      expected |= 1L << bit;
    }
    final long mask = bitCount == 64 ? -1L : (1L << bitCount) - 1;
    if ((value & mask) != expected) {
      throw new IOException(String.format(
          "Value 0x%X of flag %s at offset 0x%X does not match the listed bits (0x%X)", value & mask, leaf.path,
          leaf.offset, expected));
    }
  }

  /**
   * Checks the names of the bit elements of the flags against the flag definitions of the game. The binary data is
   * parsed as a resource of the type given by the root element, e.g. {@code ITM} for {@code ITEM_ITM}.
   */
  private static void validateFlagNames(Path gamePath, Path weiduPath, String rootTag, byte[] data, List<Leaf> flags)
      throws Exception {
    if (flags.isEmpty()) {
      return;
    }
    final int index = rootTag.lastIndexOf('_');
    if (index < 0 || index == rootTag.length() - 1) {
      throw new IOException("Cannot determine the resource type from root element " + rootTag);
    }
    final String type = rootTag.substring(index + 1).toUpperCase(Locale.ROOT);

    AppOption.WEIDU_PATH.setValue(weiduPath.toString());
    if (!BrowserMenuBar.isInstantiated()) {
      new BrowserMenuBar();
    }
    if (!Profile.openGame(gamePath)) {
      throw new IOException("Unable to load game data: " + gamePath);
    }

    final Path temp = Files.createTempFile("xml2bin", "." + type.toLowerCase(Locale.ROOT));
    Resource resource = null;
    try {
      Files.write(temp, data);
      resource = ResourceFactory.getResource(new FileResourceEntry(temp), type);
      if (resource == null) {
        throw new IOException("The built " + type + " data could not be parsed to check flag names");
      }
      if (!(resource instanceof AbstractStruct)) {
        throw new IOException("Resource type " + type + " has no structured fields; flag names cannot be checked");
      }
      final Map<Long, Flag> definitions = new HashMap<>();
      collectFlags((AbstractStruct) resource, definitions);
      for (Leaf leaf : flags) {
        final Flag flag = definitions.get(leaf.offset);
        if (flag == null) {
          throw new IOException(String.format("No flag is defined at offset 0x%X for field %s", leaf.offset,
              leaf.path));
        }
        for (Element bitElement : bitChildren(leaf.element)) {
          final int bit = Integer.parseInt(bitElement.getAttribute("bit").trim());
          final String label = flag.getString(bit);
          final String expected = PrintGameObjectsToXml.xmlName(label == null ? "Bit" + bit : label);
          if (!expected.equals(bitElement.getTagName())) {
            throw new IOException(String.format(
                "Element '%s' of flag %s at offset 0x%X is bit %d, but the game names that bit '%s'",
                bitElement.getTagName(), leaf.path, leaf.offset, bit, expected));
          }
        }
      }
    } finally {
      if (resource instanceof Closeable) {
        ((Closeable) resource).close();
      }
      Files.deleteIfExists(temp);
    }
  }

  private static void collectFlags(AbstractStruct struct, Map<Long, Flag> definitions) {
    for (StructEntry field : struct.getFields()) {
      if (field instanceof Flag) {
        definitions.put((long) field.getOffset(), (Flag) field);
      } else if (field instanceof AbstractStruct) {
        collectFlags((AbstractStruct) field, definitions);
      }
    }
  }

  private static Path resolvePath(Path workingDirectory, String value) throws IOException {
    if (value == null || value.trim().isEmpty()) {
      throw new IOException("A file path must not be empty.");
    }
    Path path = Paths.get(value);
    return path.isAbsolute() ? path : workingDirectory.resolve(path).normalize();
  }
}
