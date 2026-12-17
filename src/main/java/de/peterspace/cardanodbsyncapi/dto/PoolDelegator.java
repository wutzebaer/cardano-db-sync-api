package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** A stake address that delegates to a pool, and how active it still is. */
@Value
public class PoolDelegator {
  @NotNull String stakeAddress;

  /** ADA in lovelace on the address now, rewards not withdrawn left out */
  @NotNull long amount;

  /**
   * When the address last spent one of its outputs, in seconds since 1970: a transaction its owner
   * signed. Null if it never did
   */
  Long lastTransaction;
}
