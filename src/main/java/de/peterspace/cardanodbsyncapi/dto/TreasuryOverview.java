package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.Value;

/** The treasury of Cardano: what it holds and everything that was ever paid out of it. */
@Value
public class TreasuryOverview {
  /** Epoch the balance is from. */
  @NotNull int epoch;

  /** Lovelace in the treasury at the start of that epoch. */
  @NotNull long balance;

  /** Lovelace in the reserves at the start of that epoch: ADA that is not in circulation yet. */
  @NotNull long reserves;

  /** Newest first. */
  @NotNull List<TreasurySpending> spendings;

  /** One entry per epoch, oldest first. */
  @NotNull List<TreasuryEpoch> history;
}
