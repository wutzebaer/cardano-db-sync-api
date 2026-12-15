package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import java.util.Date;
import lombok.Value;

@Value
public class AccountStatementRow {
  @NotNull Date timestamp;
  @NotNull int epoch;
  @NotNull String txHash;
  @NotNull long withdrawn;
  @NotNull long rewards;
  @NotNull long out;
  @NotNull long in;
  @NotNull long change;
  @NotNull long sum;
  @NotNull String[] operations;

  /**
   * The message sent along with the transaction (metadata 674, CIP-20), its lines joined by line
   * breaks. Null without one and for an encrypted message.
   */
  String message;
}
