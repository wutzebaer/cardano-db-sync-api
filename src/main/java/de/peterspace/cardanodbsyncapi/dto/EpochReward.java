package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** The staking rewards a stake address was paid at the start of an epoch. */
@Value
public class EpochReward {
  /** The epoch the rewards became spendable in */
  @NotNull int epoch;

  /** Lovelace, 0 for an epoch without a payout */
  @NotNull long amount;
}
