# XmlToGameResource

Converts XML files written by [PrintGameObjectsToXml](../PrintGameObjectsToXml/README.md) back into binary Infinity
Engine resources, such as `.SPL`, `.EFF`, `.ITM` or `.CRE` files. Use it to edit field values in XML and rebuild the
binary, instead of computing byte offsets by hand.

## Usage

```bash
java -jar NearInfinity.jar --run-tool XmlToGameResource conversion.json
```

The input filename is passed to the tool. Relative paths in the JSON document are resolved relative to the directory
containing the JSON file. Forward slashes and backslashes are both accepted in paths.

## Input format

A single conversion uses the top-level `input` and `output` keys:

```json
{
  "input": "xml/TB_CL017.SPL.xml",
  "output": "build/game-resources/TB_CL017.SPL",
  "overwrite": true
}
```

Several conversions can run in one call with the `conversions` array. Each entry takes its own `input`, `output` and
optional `overwrite`. Every entry is attempted; failures are collected and reported together at the end, and the tool
exits with an error if any entry failed:

```json
{
  "conversions": [
    { "input": "xml/a.spl.xml", "output": "out/A.SPL", "overwrite": true },
    { "input": "xml/b.spl.xml", "output": "out/B.SPL" }
  ]
}
```

A complete example is in [examples/XmlToGameResource.json](examples/XmlToGameResource.json).

### Keys

- `input` (required for a single conversion): path of the XML file.
- `output` (required for a single conversion): path of the binary file to write. Missing parent folders are created.
- `overwrite` (optional, default `false`): whether an existing output file may be replaced. Without it, the tool refuses
  to overwrite a file and says so. In `conversions` entries it overrides the top-level value.
- `conversions` (optional): array of objects with `input`, `output` and `overwrite`. When present, the top-level `input`
  and `output` are not used.
- `game` (optional): path of the game's `chitin.key`. When given, the bit names of flags are checked against the game's
  flag definitions.
- `weidu` (optional, used with `game`): path of the WeiDU executable.
- `skipFlagChecks` (optional): array of entries for which the flag checks are skipped. An entry matches a flag when it
  equals the flag's hexadecimal `value` (for example `0x0000006E`, case-insensitive), or when it equals the end of the
  flag's field path (for example `Flags`).

## What is converted

The XML document carries the `offset` and `size` of every field, so the binary is rebuilt from the field values alone:

- Numeric, flag, bitmap and StringRef fields use the hexadecimal `value` attribute.
- Resource references and text fields use their element text. The text is written as ISO-8859-1 bytes and padded with
  zeros up to the field size.
- Unknown data uses the hexadecimal byte list written by the exporter, such as `00 ff 1a h`.

Editing a `value` attribute, or the text of a reference or text field, changes the corresponding binary field. Element
names are not used for the conversion, but they are used for the flag name check when `game` is given.

The exporter writes some values in a form that is not byte-for-byte the stored form, and the converter reverses these
conversions:

- An empty resource reference is written as `None` and converted back to zero bytes.
- A resource reference is written with its extension (for example `BARDSONG.SPL`). The extension is always removed
  before writing, so `1-4.ITM` is stored as `1-4`. A text field whose value happens to end in a three-character
  extension is changed the same way.
- The exporter writes resource references in upper case, so a reference stored as `bardsong` in the binary comes back
  as `BARDSONG`. Such differences are letter-case only. Other differences are not expected.

The field layout is not checked against the game's definitions, except for the flag names described below. Changing an
`offset` or `size` attribute moves or resizes the field, so keep them consistent with the other fields.

## Validation

Errors are reported with the field name and offset, for example:

```
Field TB_CL017_SPL/__abilities at offset 0x68: header ability count is 5, but 2 Spell_ability entries are present
```

The following checks run for every conversion:

- **Overlapping fields.** Two fields that share bytes are an error unless they are identical, which is accepted for an
  ability effect that is also listed as a global effect.
- **Value range.** A numeric value must fit its field size, as an unsigned or signed number.
- **Text length.** Text that is longer than its field is an error.
- **Flags.** The `value` attribute must equal the bits listed by the child elements, and each bit number must be valid
  for the field size and listed only once. Mismatches are reported with the flag's field path and offset.
- **Flag names** (only with `game`). Each child element name must match the name the game defines for that bit.
  The check parses the built binary and compares against the game's flag definitions.

For `SPL` resources (root element ending in `_SPL`), the following checks also run:

- The header ability count must equal the number of `Spell_ability` entries.
- The header effects table offset must lie inside the resource data.
- Each ability's header effect count must equal the number of `Effect` entries listed under it. This catches flattened
  or incomplete effect lists.
- Each ability's effect range (first index and count) must lie inside the resource data, and its first `Effect` must
  start at the position given by the first index.

## Example

The sample file [examples/XmlToGameResource.json](examples/XmlToGameResource.json) converts two resources. It sets `game`
and `weidu`, so the flag names are checked, and its `skipFlagChecks` entries skip one flag value and the `Flags` field.
Remove `game` and `weidu` if you do not have a game installed. The XML inputs are placeholders: export them with
PrintGameObjectsToXml first, or change the paths.

Run it from the command-line folder, after changing the paths in the JSON file:

```powershell
java -jar NearInfinity.jar --run-tool XmlToGameResource examples/XmlToGameResource.json
```

## Notes

- The conversion does not need a loaded game unless `game` is given. Without `game`, the flag names are not checked.
- The resource type for the name check comes from the root element of the XML (for example `ITEM_ITM`), not from the
  `output` extension.
