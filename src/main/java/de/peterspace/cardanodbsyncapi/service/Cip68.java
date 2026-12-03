package de.peterspace.cardanodbsyncapi.service;

/**
 * Token names of CIP-68, which start with a label of four bytes (CIP-67), and where their metadata
 * is.
 */
final class Cip68 {

  /** Label 222, the token a holder owns of an NFT. */
  static final byte[] USER_TOKEN = {0x00, 0x0d, (byte) 0xe1, 0x40};

  /**
   * SQL list of the labels of the tokens holders own (222, 333 and 444). The metadata of such a
   * token is in the datum of its reference token, which has label 100 (000643b0) and the same name.
   */
  static final String OWNED_LABELS_SQL =
      "decode('000de140','hex'), decode('0014df10','hex'), decode('001bc280','hex')";

  private Cip68() {}

  /** The name of the token a holder owns: the label and the plain name. */
  static byte[] userTokenName(byte[] plainName) {
    byte[] name = new byte[USER_TOKEN.length + plainName.length];
    System.arraycopy(USER_TOKEN, 0, name, 0, USER_TOKEN.length);
    System.arraycopy(plainName, 0, name, USER_TOKEN.length, plainName.length);
    return name;
  }

  /**
   * SQL for the CIP-25 metadata of a token in the 721 metadata tm of its mint: under the policy,
   * then under the name as text or, for names that are not text, as hex. The parameter is the alias
   * of the row that has the policy and the name.
   */
  static String cip25Sql(String asset) {
    return ("coalesce(tm.json->encode(%1$s.policy::bytea, 'hex')->encode(%1$s.name::bytea, 'escape'),"
            + " tm.json->encode(%1$s.policy::bytea, 'hex')->encode(%1$s.name::bytea, 'hex'))")
        .formatted(asset);
  }
}
