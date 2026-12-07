package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** A pool that has retired or announced its retirement, and the ADA still delegated to it. */
@Value
public class RetiredPool {
  @NotNull String poolHash;
  String tickerName;
  String name;

  /** Epoch the retirement took effect: in the future while the pool still announces it */
  @NotNull int retiringEpoch;

  /** Stake addresses holding ADA whose delegation to this pool its retirement cleared */
  @NotNull long delegators;

  /** ADA in lovelace on those stake addresses now, rewards not withdrawn left out */
  @NotNull long amount;
}
