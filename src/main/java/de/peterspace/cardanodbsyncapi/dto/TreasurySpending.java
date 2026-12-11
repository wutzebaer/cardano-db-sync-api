package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** ADA that left the treasury of Cardano in one go. */
@Value
public class TreasurySpending {
  /**
   * "vote": a treasury withdrawal that was voted on and enacted. "transfer": a transfer signed by
   * the founding entities, from the time before governance was on chain.
   */
  @NotNull String kind;

  /** Epoch the ADA left the treasury in. */
  @NotNull int epoch;

  /** Start of that epoch for a vote, time of the last transaction for a transfer, in seconds. */
  @NotNull long time;

  /** Lovelace */
  @NotNull long amount;

  /** Stake addresses the ADA went to. */
  @NotNull int recipients;

  /** Title of the governance action, null for a transfer or if the action states none. */
  String title;

  /**
   * Transaction of the governance action or of the transfer. Null for the transfers of an epoch
   * that took several transactions.
   */
  String txHash;

  /** Index of the governance action in its transaction, null for a transfer. */
  Integer index;
}
