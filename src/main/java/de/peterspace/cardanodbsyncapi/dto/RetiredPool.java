package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** A pool that has retired or announced its retirement, and the ADA still delegated to it. */
@Value
public class RetiredPool {
  @NotNull String poolHash;
  String tickerName;
  String name;

  /** First epoch without the pool: in the future while the pool still announces it */
  @NotNull int retiringEpoch;

  /** Stake addresses whose last delegation is to this pool and that hold ADA */
  @NotNull long delegators;

  /** ADA in lovelace on those stake addresses now, rewards not withdrawn left out */
  @NotNull long amount;
}
