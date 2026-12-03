package de.peterspace.cardanodbsyncapi.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import de.peterspace.cardanodbsyncapi.service.HandleService.HandleCandidate;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class HandleServiceTest {

  private static byte[] labeled(int a, int b, int c, int d, String name) {
    byte[] plain = name.getBytes(StandardCharsets.UTF_8);
    byte[] result = new byte[4 + plain.length];
    result[0] = (byte) a;
    result[1] = (byte) b;
    result[2] = (byte) c;
    result[3] = (byte) d;
    System.arraycopy(plain, 0, result, 4, plain.length);
    return result;
  }

  private static HandleCandidate handle(
      String name, boolean manualDefault, boolean og, long ogNumber, long createdSlot) {
    return new HandleCandidate("stake1", name, manualDefault, og, ogNumber, createdSlot);
  }

  private static String defaultOf(HandleCandidate... candidates) {
    return List.of(candidates).stream()
        .min(HandleService.DEFAULT_HANDLE_ORDER)
        .orElseThrow()
        .name();
  }

  @Test
  void aHandleIsNamedByItsAsset() {
    assertEquals("tools", HandleService.handleName("tools".getBytes(StandardCharsets.UTF_8)));
    // the token a holder owns of a CIP-68 handle
    assertEquals("tools", HandleService.handleName(labeled(0x00, 0x0d, 0xe1, 0x40, "tools")));
    assertEquals(
        "tools",
        new String(
            Cip68.userTokenName("tools".getBytes(StandardCharsets.UTF_8)),
            4,
            5,
            StandardCharsets.UTF_8));
  }

  @Test
  void otherAssetsOfThePolicyAreNoHandle() {
    // the reference token of a CIP-68 handle
    assertNull(HandleService.handleName(labeled(0x00, 0x06, 0x43, 0xb0, "tools")));
    assertNull(HandleService.handleName(new byte[0]));
    assertNull(HandleService.handleName(new byte[] {0x00, 0x0d, (byte) 0xe1, 0x40}));
  }

  @Test
  void handlesAreLowerCase() {
    assertEquals("tools", new String(HandleService.plainName("Tools"), StandardCharsets.UTF_8));
  }

  @Test
  void theHandleTheHolderChoseIsTheDefault() {
    assertEquals(
        "longer", defaultOf(handle("a", false, true, 1, 1), handle("longer", true, false, 0, 9)));
  }

  @Test
  void thenTheLowestOgNumberThenTheShortestThenTheOldest() {
    assertEquals(
        "og7",
        defaultOf(
            handle("a", false, false, 0, 1),
            handle("og7", false, true, 7, 9),
            handle("og9", false, true, 9, 1)));
    // a legacy OG handle has no number on chain and comes after those that have one
    assertEquals(
        "og7", defaultOf(handle("og", false, true, 0, 1), handle("og7", false, true, 7, 9)));
    assertEquals(
        "ab", defaultOf(handle("abc", false, false, 0, 1), handle("ab", false, false, 0, 9)));
    assertEquals(
        "old", defaultOf(handle("new", false, false, 0, 9), handle("old", false, false, 0, 1)));
    assertEquals(
        "aaa", defaultOf(handle("bbb", false, false, 0, 1), handle("aaa", false, false, 0, 1)));
  }
}
