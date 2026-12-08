package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** Where an ADA Handle is held. */
@Value
public class HandleAddress {
  /** The stake address of the holder, the payment address itself if it has no stake key. */
  @NotNull String address;

  /** The payment address the handle lies at: what is sent to the handle goes there. */
  @NotNull String paymentAddress;
}
