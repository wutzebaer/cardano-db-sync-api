package de.peterspace.cardanodbsyncapi.util;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/** Bytes as hex text and back, as hashes, policies and token names come in and go out. */
public final class HexBytes {

  private static final HexFormat HEX = HexFormat.of();

  private HexBytes() {}

  /** The bytes of a hex text. Text that is not hex is the caller's mistake. */
  public static byte[] decode(String hex) {
    try {
      return HEX.parseHex(hex);
    } catch (IllegalArgumentException e) {
      throw new InvalidInputException("Not a hex text: " + hex);
    }
  }

  /** Lower case hex of the bytes, null for null. */
  public static String encode(byte[] bytes) {
    return bytes == null ? null : HEX.formatHex(bytes);
  }

  /** The text the hex spells in UTF-8, null if it is not hex or not valid UTF-8. */
  public static String utf8(String hex) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .decode(ByteBuffer.wrap(HEX.parseHex(hex)))
          .toString();
    } catch (IllegalArgumentException | CharacterCodingException e) {
      return null;
    }
  }
}
