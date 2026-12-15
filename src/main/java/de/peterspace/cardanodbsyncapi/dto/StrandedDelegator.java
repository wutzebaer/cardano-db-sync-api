package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** A stake address whose delegation a pool retirement cleared, and how active it still is. */
@Value
public class StrandedDelegator {
  @NotNull String stakeAddress;

  /** Epoch of the retirement that cleared its delegation: a pool can retire more than once */
  @NotNull int retiringEpoch;

  /** ADA in lovelace on the address now, rewards not withdrawn left out */
  @NotNull long amount;

  /**
   * When the address last spent one of its outputs, in seconds since 1970: a transaction its owner
   * signed. Null if it never did
   */
  Long lastTransaction;

  /** The retired pool the address is stranded on */
  @NotNull String poolHash;
}
