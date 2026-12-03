package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

@Value
public class Utxo {
  @NotNull String txHash;
  @NotNull int txIndex;
  String maPolicyId;
  String maName;
  @NotNull long value;
  @NotNull String owningAddress;

  /** An address the transaction of the output spent from, null if none is known. */
  String sourceAddress;
}
