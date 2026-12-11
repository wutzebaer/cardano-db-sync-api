package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** What the treasury held at the start of an epoch. */
@Value
public class TreasuryEpoch {
  @NotNull int epoch;

  /** Lovelace */
  @NotNull long balance;
}
