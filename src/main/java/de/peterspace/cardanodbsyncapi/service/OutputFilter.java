package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardano.javalib.CardanoUtils;
import de.peterspace.cardano.javalib.CardanoUtils.AddressType;
import de.peterspace.cardanodbsyncapi.util.HexBytes;

/**
 * How a query finds the outputs txo of an address: a stake address by its stake part, any other by
 * its payment part.
 *
 * @param join joined to tx_out txo, may be empty
 * @param where condition with one parameter, which is the hash
 */
record OutputFilter(String join, String where, byte[] hash) {

  /** Condition on an output whose address has the payment part given as the parameter. */
  private static final String PAYMENT_CRED_MATCHES =
      "txo.address_id in (select a.id from address a where a.payment_cred=?) ";

  static OutputFilter of(String address) {
    if (CardanoUtils.determineAddressType(address) == AddressType.STAKE_ADDRESS) {
      return new OutputFilter(
          "join stake_address sa on sa.id=txo.stake_address_id ",
          "sa.hash_raw=? ",
          HexBytes.decode(CardanoUtils.stakeToHash(address)));
    }
    return new OutputFilter(
        "", PAYMENT_CRED_MATCHES, HexBytes.decode(CardanoUtils.extractPaymentHash(address)));
  }
}
