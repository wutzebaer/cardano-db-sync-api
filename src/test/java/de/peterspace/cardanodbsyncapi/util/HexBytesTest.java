package de.peterspace.cardanodbsyncapi.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class HexBytesTest {

  @Test
  void hexOfEitherCaseIsRead() {
    assertArrayEquals(new byte[] {0x0a, (byte) 0xff}, HexBytes.decode("0aFF"));
    assertArrayEquals(new byte[0], HexBytes.decode(""));
  }

  @Test
  void whatIsNotHexIsTheCallersMistake() {
    assertThrows(InvalidInputException.class, () -> HexBytes.decode("zz"));
    assertThrows(InvalidInputException.class, () -> HexBytes.decode("abc"));
  }

  @Test
  void bytesAreWrittenInLowerCase() {
    assertEquals("0aff", HexBytes.encode(new byte[] {0x0a, (byte) 0xff}));
    assertNull(HexBytes.encode(null));
  }

  @Test
  void onlyValidUtf8IsText() {
    assertEquals("Token", HexBytes.utf8("546f6b656e"));
    assertNull(HexBytes.utf8("ff"));
    assertNull(HexBytes.utf8("zz"));
  }
}
