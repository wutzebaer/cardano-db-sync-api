package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardano.javalib.CardanoUtils;
import de.peterspace.cardano.javalib.CardanoUtils.AddressType;
import de.peterspace.cardanodbsyncapi.dto.AccountStatementRow;
import de.peterspace.cardanodbsyncapi.dto.ReturnAddress;
import de.peterspace.cardanodbsyncapi.dto.StakeAddress;
import de.peterspace.cardanodbsyncapi.dto.StakeReturnAddress;
import de.peterspace.cardanodbsyncapi.dto.Utxo;
import de.peterspace.cardanodbsyncapi.util.HexBytes;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/**
 * Addresses and what they hold: unspent outputs, the address to send something back to, stake
 * addresses and statements.
 */
@Service
@RequiredArgsConstructor
public class AddressService {

  private final JdbcTemplate jdbcTemplate;

  public List<Utxo> getUtxos(String addr) {

    OutputFilter filter = OutputFilter.of(addr);

    String query =
        String.format(
            """
            select
            	tx.hash tx_hash,
            	txo."index" tx_index,
            	null ma_policy_id,
            	null ma_name,
            	txo.value,
            	(select a.address from address a where a.id = txo.address_id) owning_address,
            	(
            		select a.address
            		from tx_out src
            		join address a on a.id = src.address_id
            		where src.consumed_by_tx_id = txo.tx_id
            		limit 1
            	) source_address
            from tx_out txo
            %s
            join tx on tx.id = txo.tx_id
            where
            	txo.consumed_by_tx_id is null
            	and %s
            union
            select
            	tx.hash,
            	txo."index",
            	ma."policy",
            	ma."name",
            	mto.quantity,
            	(select a.address from address a where a.id = txo.address_id) owning_address,
            	(
            		select a.address
            		from tx_out src
            		join address a on a.id = src.address_id
            		where src.consumed_by_tx_id = txo.tx_id
            		limit 1
            	) source_address
            from tx_out txo
            %s
            join tx on tx.id = txo.tx_id
            join ma_tx_out mto on mto.tx_out_id=txo.id
            join multi_asset ma on ma.id=mto.ident
            where
            	txo.consumed_by_tx_id is null
            	and %s
            """,
            filter.join(), filter.where(), filter.join(), filter.where());
    return jdbcTemplate.query(
        query,
        (rs, rowNum) ->
            new Utxo(
                HexBytes.encode(rs.getBytes("tx_hash")),
                rs.getInt("tx_index"),
                HexBytes.encode(rs.getBytes("ma_policy_id")),
                HexBytes.encode(rs.getBytes("ma_name")),
                rs.getLong("value"),
                rs.getString("owning_address"),
                rs.getString("source_address")),
        filter.hash(),
        filter.hash());
  }

  public ReturnAddress getReturnAddress(String stakeAddress) {
    try {
      AddressType addressType = CardanoUtils.determineAddressType(stakeAddress);

      if (addressType == AddressType.SERVICE_ADDRESS) {
        return new ReturnAddress(stakeAddress);
      }

      if (addressType == AddressType.SHELLY_ADDRESS) {
        StakeAddress stake = getStakeAddress(stakeAddress);
        if (stake == null) {
          // an address without a stake part, or one the chain has not seen
          return null;
        }
        stakeAddress = stake.getAddress();
      }

      return jdbcTemplate.queryForObject(
          """
          select (select a.address from address a where a.id = txo.address_id) address
          from stake_address sa
          join tx_out txo on txo.stake_address_id=sa.id
          where sa."view"=?
          -- "+ 0" keeps the planner from walking the whole primary key to find the first row
          order by txo.id + 0
          limit 1
          """,
          (rs, rowNum) -> new ReturnAddress(rs.getString("address")),
          stakeAddress);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  public List<StakeReturnAddress> getReturnAddresses(List<String> stakeAddresses) {
    if (stakeAddresses.isEmpty()) {
      return List.of();
    }
    return jdbcTemplate.query(
        """
        select sa."view" stake_address, first_out.address
        from stake_address sa
        join lateral (
        	select (select a.address from address a where a.id = txo.address_id) address
        	from tx_out txo
        	where txo.stake_address_id=sa.id
        	-- "+ 0" keeps the planner from walking the whole primary key to find the first row
        	order by txo.id + 0
        	limit 1
        ) first_out on true
        where sa."view" = any(?)
        """,
        (rs, rowNum) ->
            new StakeReturnAddress(rs.getString("stake_address"), rs.getString("address")),
        (Object) stakeAddresses.toArray(String[]::new));
  }

  public StakeAddress getStakeAddress(String address) {
    try {
      // the address table holds every address once, together with its stake part
      return jdbcTemplate.queryForObject(
          """
          select sa."view" stakeAddress
          from address a
          join stake_address sa on sa.id=a.stake_address_id
          where a.address=?
          limit 1
          """,
          (rs, rowNum) -> new StakeAddress(rs.getString("stakeAddress")),
          address);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  public StakeAddress getStakeAddressByHash(String stakeAddressHash) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select view stakeAddress from stake_address sa where sa.hash_raw=?;
          """,
          (rs, rowNum) -> new StakeAddress(rs.getString("stakeAddress")),
          HexBytes.decode(stakeAddressHash));
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  public StakeAddress getStakeHashByAddress(String stakeAddress) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select hash_raw hash from stake_address sa where sa.view=?;
          """,
          (rs, rowNum) -> new StakeAddress(HexBytes.encode(rs.getBytes("hash"))),
          stakeAddress);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /** Start of an epoch in seconds: epochs last 432,000 seconds since the Shelley era began. */
  private static final String EPOCH_START_SQL = "rw.earned_epoch * 432000 + 1506203091";

  /**
   * A statement: the movements, given as selects joined with union all, added up per transaction
   * with a running balance, the latest first.
   */
  private static final String STATEMENT =
      """
      select
      	"time" "timestamp",
      	min("epoch_no") epoch,
      	min(encode(hash, 'hex')) tx_hash,
      	sum("WITHDRAWN") withdrawn,
      	sum("REWARDS") rewards,
      	sum("OUT") "OUT",
      	sum("IN") "IN",
      	(sum("IN")-sum("OUT")-sum("WITHDRAWN")+sum("REWARDS")) "change",
      	sum(sum("IN")-sum("OUT")-sum("WITHDRAWN")+sum("REWARDS")) over (order by min("time") asc, txId asc rows between unbounded preceding and current row),
      	string_agg(distinct "TYPE", ',') operations,
      	(select case
      			when jsonb_exists(tm.json, 'enc') then null
      			when jsonb_typeof(tm.json->'msg') = 'array' then
      				(select string_agg(e.line, E'\\n' order by e.n) from jsonb_array_elements_text(tm.json->'msg') with ordinality e(line, n))
      			when jsonb_typeof(tm.json->'msg') = 'string' then tm.json->>'msg'
      		end
      		from tx_metadata tm where tm.tx_id = txId and tm.key = 674 limit 1) message
      	from (
      {movements}
      ) movings
      group by "timestamp", txId
      order by "timestamp" desc, txId desc
      """;

  /**
   * What came in with the outputs to2 of an owner and what went out when they were spent. The owner
   * is a join or a condition on to2 with one parameter, so the result has two.
   */
  private static String received(String owner) {
    return """
    		-- normal input
    		select
    			t2.id txId,
    			b2.time,
    			b2.epoch_no,
    			t2.hash,
    			'IN' "TYPE",
    			0 "OUT",
    			to2.value "IN",
    			0 "WITHDRAWN",
    			0 "REWARDS"
    		from tx_out to2
    		join tx t2 on t2.id=to2.tx_id
    		join block b2 on b2.id=t2.block_id
    		{owner}
    		union all
    		-- normal output
    		select
    			t2.id txId,
    			b2.time,
    			b2.epoch_no,
    			t2.hash,
    			'OUT' "TYPE",
    			to2.value "OUT",
    			0 "IN",
    			0 "WITHDRAWN",
    			0 "REWARDS"
    		from tx_out to2
    		join tx t2 on t2.id=to2.consumed_by_tx_id
    		join block b2 on b2.id=t2.block_id
    		{owner}
    """
        .replace("{owner}", owner);
  }

  /** Withdrawals and rewards of a stake address, each with one parameter. */
  private static final String WITHDRAWN_AND_EARNED =
      """
      		union all
      		-- withdrawn
      		select
      			t2.id txId,
      			b2.time,
      			b2.epoch_no,
      			t2.hash,
      			'WITHDRAW' "TYPE",
      			0 "OUT",
      			0 "IN",
      			wi.amount "WITHDRAWN",
      			0 "REWARDS"
      		from withdrawal wi
      		join tx t2 on t2.id=wi.tx_id
      		join block b2 on b2.id=t2.block_id
      		join stake_address sa on sa.id=wi.addr_id
      		where sa."view" = ?
      		union all
      		-- generated reward
      		select
      			0 "txId",
      			-- start of the epoch, calculated: "epoch" is a view that aggregates the current epoch's blocks on every lookup
      			TO_TIMESTAMP({epochStart}) at time zone 'utc',
      			rw.earned_epoch epoch_no,
      			null hash,
      			'REWARD_'||rw."type" "TYPE",
      			0 "OUT",
      			0 "IN",
      			0 "WITHDRAWN",
      			rw.amount "REWARDS"
      		from reward rw
      		join stake_address sa on sa.id=rw.addr_id
      		where sa."view" = ?
      """
          .replace("{epochStart}", EPOCH_START_SQL);

  /** Every transaction that moved ADA of an address, or of a stake address with its rewards. */
  public List<AccountStatementRow> getStatement(String address) {
    if (address.startsWith("stake")) {
      String movements =
          received("join stake_address sa on sa.id=to2.stake_address_id\n\t\twhere sa.\"view\" = ?")
              + WITHDRAWN_AND_EARNED;
      return jdbcTemplate.query(
          STATEMENT.replace("{movements}", movements),
          STATEMENT_ROW,
          address,
          address,
          address,
          address);
    }
    byte[] paymentCred = HexBytes.decode(CardanoUtils.extractPaymentHash(address));
    String movements =
        received("where to2.address_id in (select a.id from address a where a.payment_cred = ?)");
    return jdbcTemplate.query(
        STATEMENT.replace("{movements}", movements), STATEMENT_ROW, paymentCred, paymentCred);
  }

  private static final RowMapper<AccountStatementRow> STATEMENT_ROW =
      (result, rowNum) ->
          new AccountStatementRow(
              result.getTimestamp("timestamp"),
              result.getInt("epoch"),
              result.getString("tx_hash"),
              result.getLong("withdrawn"),
              result.getLong("rewards"),
              result.getLong("OUT"),
              result.getLong("IN"),
              result.getLong("change"),
              result.getLong("sum"),
              result.getString("operations").split(","),
              result.getString("message"));
}
