package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import java.math.BigInteger;
import lombok.Value;

@Value
public class TokenDetails {
  @NotNull long slotNo;
  @NotNull String maPolicyId;
  @NotNull String maName;
  @NotNull String fingerprint;
  String metadata;
  Integer cip;
  @NotNull String maPolicyScript;
  @NotNull String txHash;
  /** The sum of all mints and burns, which can exceed a long (one token sums to 18,446,744,073,709,551,514). */
  @NotNull BigInteger totalSupply;
}
