package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.util.HexBytes;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * The metadata of a token as one JSON object, whichever standard it was written in, and the name
 * and image it gives the token. Needs no database.
 */
public final class TokenMetadata {

  private static final ObjectMapper MAPPER = JsonMapper.builder().build();

  private TokenMetadata() {}

  /**
   * The metadata of a token: from the datum of its reference token (CIP-68) if there is one, else
   * from the 721 metadata of its mint (CIP-25), null without either. db-sync stores a datum as
   * Plutus JSON ({"bytes":"6e616d65"}, {"map":[{"k":...,"v":...}]}), which is turned into plain
   * JSON.
   */
  public static JsonNode resolve(
      String cip68Raw, String cip25Json, String policyHex, String nameHex) {
    try {
      if (cip68Raw != null) {
        return unwrap721(fromPlutus(MAPPER.readTree(cip68Raw)), policyHex, nameHex);
      }
      if (cip25Json != null) {
        return MAPPER.readTree(cip25Json);
      }
      return null;
    } catch (JacksonException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The name the metadata gives, else its ticker, else the asset name if that is text. */
  public static String name(JsonNode metadata, String nameHex) {
    String name = textOf(metadata, "name");
    if (name != null) {
      return name;
    }
    name = textOf(metadata, "ticker");
    if (name != null) {
      return name;
    }
    return utf8AssetName(nameHex);
  }

  /** The image the metadata gives, else its logo. */
  public static String image(JsonNode metadata) {
    String image = textOf(metadata, "image");
    return image != null ? image : textOf(metadata, "logo");
  }

  /**
   * Some datums wrap the metadata like CIP-25 does, under 721, the policy and the name without its
   * label.
   */
  private static JsonNode unwrap721(JsonNode converted, String policyHex, String nameHex) {
    if (converted == null || !converted.has("721")) {
      return converted;
    }
    JsonNode nested = converted.path("721").path(policyHex);
    if (nameHex.length() < 8) {
      return null;
    }
    String rest = nameHex.substring(8);
    if (nested.has(rest)) {
      return nested.get(rest);
    }
    String utf8 = HexBytes.utf8(rest);
    return utf8 != null && nested.has(utf8) ? nested.get(utf8) : null;
  }

  private static JsonNode fromPlutus(JsonNode data) {
    if (data == null || data.isNull() || data.isMissingNode()) {
      return null;
    }
    if (data.has("bytes")) {
      String hex = text(data.get("bytes"));
      String utf8 = HexBytes.utf8(hex);
      return StringNode.valueOf(utf8 != null ? utf8 : hex);
    }
    if (data.has("int")) {
      return data.get("int");
    }
    if (data.has("list")) {
      ArrayNode array = JsonNodeFactory.instance.arrayNode();
      for (JsonNode e : data.get("list")) {
        array.add(fromPlutus(e));
      }
      return array;
    }
    if (data.has("map")) {
      ObjectNode object = JsonNodeFactory.instance.objectNode();
      for (JsonNode elem : data.get("map")) {
        JsonNode keyNode = elem.get("k");
        if (keyNode == null) {
          continue;
        }
        JsonNode convertedKey = fromPlutus(keyNode);
        if (convertedKey == null || !convertedKey.isValueNode()) {
          continue;
        }
        object.set(text(convertedKey), fromPlutus(elem.get("v")));
      }
      return object;
    }
    return null;
  }

  private static String utf8AssetName(String nameHex) {
    if (nameHex == null || nameHex.isEmpty()) {
      return null;
    }
    String hex = hasCip67Label(nameHex) ? nameHex.substring(8) : nameHex;
    return hex.isEmpty() ? null : HexBytes.utf8(hex);
  }

  /** A label is four bytes that start and end with a zero nibble. */
  private static boolean hasCip67Label(String nameHex) {
    return nameHex.length() >= 8 && nameHex.charAt(0) == '0' && nameHex.charAt(7) == '0';
  }

  /** A field as text. Long texts are written as an array of pieces, which are put together. */
  private static String textOf(JsonNode metadata, String field) {
    if (metadata == null || !metadata.has(field) || metadata.get(field).isNull()) {
      return null;
    }
    JsonNode node = metadata.get(field);
    if (node.isArray()) {
      StringBuilder joined = new StringBuilder();
      for (JsonNode part : node) {
        joined.append(text(part));
      }
      return joined.isEmpty() ? null : joined.toString();
    }
    return text(node);
  }

  /**
   * The text of a value; an object or array has none (Jackson 3 would throw instead of giving "").
   */
  private static String text(JsonNode node) {
    return node.isValueNode() ? node.asString() : "";
  }
}
