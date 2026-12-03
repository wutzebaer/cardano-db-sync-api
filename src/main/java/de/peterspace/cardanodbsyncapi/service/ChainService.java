package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.SlotBlock;
import de.peterspace.cardanodbsyncapi.dto.TxOut;
import de.peterspace.cardanodbsyncapi.util.HexBytes;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Transactions, blocks and how far the chain is. */
@Service
@RequiredArgsConstructor
public class ChainService {

  private final JdbcTemplate jdbcTemplate;

  public String getTransactionMetadata(String txId) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select json_agg(tm."json" order by tm.key)
          from tx t
          join tx_metadata tm on tm.tx_id=t.id
          where t.hash=?
          """,
          (rs, rowNum) -> rs.getString(1),
          HexBytes.decode(txId));
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  public List<TxOut> getTransactionOutputs(String txId) {
    return jdbcTemplate.query(
        """
        select a.address, txo.value
        from tx t
        join tx_out txo on txo.tx_id=t.id
        join address a on a.id=txo.address_id
        where t.hash=?
        """,
        (rs, rowNum) -> new TxOut(rs.getString("address"), rs.getLong("value")),
        HexBytes.decode(txId));
  }

  public Boolean isTransactionConfirmed(String txId) {
    return jdbcTemplate.queryForObject(
        """
        select count(*) from tx where hash=?
        """,
        (rs, rowNum) -> rs.getBoolean(1),
        HexBytes.decode(txId));
  }

  public Long getTip() {
    return jdbcTemplate.queryForObject(
        """
        select max(slot_no) from block
        """,
        (rs, rowNum) -> rs.getLong(1));
  }

  /**
   * The epoch the chain is in. "epoch" is a view that aggregates the current epoch on every lookup,
   * the blocks know it too.
   */
  public int currentEpoch() {
    return jdbcTemplate.queryForObject("select max(epoch_no) from block", Integer.class);
  }

  /**
   * The first block in or after a slot. When a pool was leader in the slot and its block is not on
   * the chain, this block took the height the pool's block would have had: in the same slot it won
   * a slot battle, in a later slot a height battle.
   */
  public SlotBlock getBlockFrom(long slot) {
    List<SlotBlock> blocks =
        jdbcTemplate.query(
            """
            select b.slot_no, b.block_no, ph."view" pool_hash,
            	(select pod.ticker_name from off_chain_pool_data pod where pod.pool_id = ph.id order by pod.pmr_id desc limit 1) ticker
            from block b
            join slot_leader sl on sl.id = b.slot_leader_id
            left join pool_hash ph on ph.id = sl.pool_hash_id
            where b.slot_no >= ?
            order by b.slot_no
            limit 1
            """,
            (rs, rowNum) ->
                new SlotBlock(
                    rs.getLong("slot_no"),
                    rs.getLong("block_no"),
                    rs.getString("pool_hash"),
                    rs.getString("ticker")),
            slot);
    return blocks.isEmpty() ? null : blocks.get(0);
  }
}
