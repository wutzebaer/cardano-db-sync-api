package de.peterspace.cardanodbsyncapi.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class TokenMetadataTest {

  private static final String POLICY = "ff".repeat(28);

  /** Label 222 and the name "NFT". */
  private static final String NAME = "000de140" + "4e4654";

  @Test
  void cip25MetadataIsTakenAsItIs() {
    JsonNode metadata =
        TokenMetadata.resolve(null, "{\"name\":\"A\",\"image\":\"ipfs://abc\"}", POLICY, "41");
    assertEquals("A", TokenMetadata.name(metadata, "41"));
    assertEquals("ipfs://abc", TokenMetadata.image(metadata));
  }

  @Test
  void withoutMetadataThereIsNone() {
    assertNull(TokenMetadata.resolve(null, null, POLICY, "41"));
    assertNull(TokenMetadata.image(null));
  }

  @Test
  void aDatumIsTurnedIntoPlainJson() {
    String datum =
        """
        {"map":[
          {"k":{"bytes":"6e616d65"},"v":{"bytes":"48656c6c6f"}},
          {"k":{"bytes":"6e"},"v":{"int":5}},
          {"k":{"bytes":"6c"},"v":{"list":[{"bytes":"ff"}]}}
        ]}
        """;
    JsonNode metadata = TokenMetadata.resolve(datum, null, POLICY, NAME);
    // bytes that are text become text, others stay hex
    assertEquals("{\"name\":\"Hello\",\"n\":5,\"l\":[\"ff\"]}", metadata.toString());
    assertEquals("Hello", TokenMetadata.name(metadata, NAME));
  }

  @Test
  void aDatumWinsOverTheMetadataOfTheMint() {
    String datum = "{\"map\":[{\"k\":{\"bytes\":\"6e616d65\"},\"v\":{\"bytes\":\"48656c6c6f\"}}]}";
    JsonNode metadata = TokenMetadata.resolve(datum, "{\"name\":\"old\"}", POLICY, NAME);
    assertEquals("Hello", TokenMetadata.name(metadata, NAME));
  }

  @Test
  void aDatumWrappedLikeCip25IsUnwrapped() {
    // {"721": {<policy>: {"NFT": {"name": "Inner"}}}}
    String datum =
        """
        {"map":[{"k":{"bytes":"373231"},"v":{"map":[{"k":{"bytes":"%s"},"v":{"map":[
          {"k":{"bytes":"4e4654"},"v":{"map":[{"k":{"bytes":"6e616d65"},"v":{"bytes":"496e6e6572"}}]}}
        ]}}]}}]}
        """
            .formatted(POLICY);
    JsonNode metadata = TokenMetadata.resolve(datum, null, POLICY, NAME);
    assertEquals("{\"name\":\"Inner\"}", metadata.toString());
    // a token the wrapped metadata does not list has none
    assertNull(TokenMetadata.resolve(datum, null, POLICY, "000de140" + "58"));
  }

  @Test
  void theNameFallsBackToTheTickerAndThenToTheAssetName() {
    assertEquals(
        "TCK",
        TokenMetadata.name(
            TokenMetadata.resolve(null, "{\"ticker\":\"TCK\"}", POLICY, "41"), "41"));
    JsonNode empty = TokenMetadata.resolve(null, "{}", POLICY, "546f6b656e");
    assertEquals("Token", TokenMetadata.name(empty, "546f6b656e"));
    // the label of a CIP-68 token is not part of its name
    assertEquals("NFT", TokenMetadata.name(empty, NAME));
    // an asset name that is not text is no name
    assertNull(TokenMetadata.name(empty, "ff"));
    assertNull(TokenMetadata.name(empty, ""));
  }

  @Test
  void aTextWrittenInPiecesIsPutTogether() {
    JsonNode metadata =
        TokenMetadata.resolve(null, "{\"image\":[\"ipfs://\",\"abc\"],\"name\":[]}", POLICY, "41");
    assertEquals("ipfs://abc", TokenMetadata.image(metadata));
    // no pieces, no name: the asset name is used
    assertEquals("A", TokenMetadata.name(metadata, "41"));
  }

  @Test
  void theImageFallsBackToTheLogo() {
    JsonNode metadata =
        TokenMetadata.resolve(null, "{\"logo\":\"data:x\",\"image\":null}", POLICY, "41");
    assertEquals("data:x", TokenMetadata.image(metadata));
  }

  @Test
  void anObjectWhereATextIsExpectedIsAnEmptyText() {
    JsonNode metadata =
        TokenMetadata.resolve(null, "{\"image\":{\"a\":1},\"name\":7}", POLICY, "41");
    assertEquals("", TokenMetadata.image(metadata));
    assertEquals("7", TokenMetadata.name(metadata, "41"));
  }
}
