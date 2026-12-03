package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

@Value
public class TokenListItem {
  Long maMintId;
  Long slotNo;
  @NotNull String maPolicyId;
  @NotNull String maName;
  @NotNull String maFingerprint;
  @NotNull long quantity;

  /** Null for a token whose metadata has no name and whose asset name is not text. */
  String name;

  /** Null for a token whose metadata has no image. */
  String image;

  Integer cip;
}
