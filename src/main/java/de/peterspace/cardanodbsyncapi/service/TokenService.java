package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.OwnerInfo;
import de.peterspace.cardanodbsyncapi.dto.PolicyCollection;
import de.peterspace.cardanodbsyncapi.dto.PolicyRoyalties;
import de.peterspace.cardanodbsyncapi.dto.TokenDetails;
import de.peterspace.cardanodbsyncapi.dto.TokenHolder;
import de.peterspace.cardanodbsyncapi.dto.TokenListItem;
import de.peterspace.cardanodbsyncapi.util.HexBytes;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Tokens with their metadata: the feed of mints, search, what an address holds, details, royalties,
 * collections and holders.
 */
@Service
@RequiredArgsConstructor
public class TokenService {

  private final JdbcTemplate jdbcTemplate;
  private final MaterializedViews materializedViews;
  private final HandleService handleService;

  public List<TokenListItem> getTokenFeed(Long afterMintid, Long beforeMintid) {
    List<String> filters = new ArrayList<String>();
    List<Object> filterParams = new ArrayList<Object>();

    if (afterMintid != null) {
      filters.add("and mtm.id > ?");
      filterParams.add(afterMintid);
    }

    if (beforeMintid != null) {
      filters.add("and mtm.id < ?");
      filterParams.add(beforeMintid);
    }

    return jdbcTemplate.query(
        """
        select
        	mtm.id ma_mint_id
        	,b.slot_no
        	,ma."policy" ma_policy_id
        	,ma.name ma_name
        	,ma.fingerprint ma_fingerprint
        	,mtm.quantity
        	,c68.cip68
        	,{cip25} cip25
        from ma_tx_mint mtm
        join multi_asset ma on ma.id = mtm.ident
        join tx on tx.id = mtm.tx_id
        join block b on b.id = tx.block_id
        left join tx_metadata tm on tm.tx_id = tx.id and tm.key=721
        left join lateral (select ct_cip68_metadata(ma."policy", ma.name) cip68) c68 on true
        where true
        and mtm.quantity > 0
        and coalesce(c68.cip68, {cip25}) is not null
        """
                .replace("{cip25}", Cip68.cip25Sql("ma"))
            + String.join(" ", filters)
            + """

            order by mtm.id desc
            limit 100
            """,
        (rs, rowNum) -> toTokenListItem(rs, rs.getLong("ma_mint_id"), rs.getLong("slot_no")),
        filterParams.toArray());
  }

  public List<TokenListItem> getTokenSearch(String filter, String after) {
    List<String> filters = new ArrayList<String>();
    List<Object> filterParams = new ArrayList<Object>();

    if ((filter == null || filter.isBlank())) {
      return List.of();
    }
    filter = filter.trim();
    String[] bits = filter.split("\\.");
    if (bits.length == 2 && bits[0].length() == 56) {
      filters.add("and ma.\"policy\"=? and ma.name=?");
      filterParams.add(HexBytes.decode(bits[0]));
      filterParams.add(HexBytes.decode(bits[1]));
    } else if (bits.length == 1 && bits[0].length() == 56) {
      filters.add("and ma.\"policy\"=?");
      filterParams.add(HexBytes.decode(bits[0]));
    } else if (bits[0].length() == 44 && bits[0].startsWith("asset")) {
      filters.add("and ma.fingerprint=?");
      filterParams.add(bits[0]);
    } else if (filter.startsWith("$") && filter.length() > 1) {
      byte[] handleName = HandleService.plainName(filter.substring(1));
      filters.add("and ma.\"policy\"=? and ma.name in (?, ?)");
      filterParams.add(handleService.policy());
      filterParams.add(handleName);
      filterParams.add(Cip68.userTokenName(handleName));
    } else {
      return List.of();
    }

    if ((after != null && !after.isBlank())) {
      String[] afterBits = after.trim().split("\\.");
      if (afterBits.length != 2 || afterBits[0].length() != 56) {
        return List.of();
      }
      filters.add("and (ma.\"policy\", ma.name) > (?, ?)");
      filterParams.add(HexBytes.decode(afterBits[0]));
      filterParams.add(HexBytes.decode(afterBits[1]));
    }

    filters.add(
        """
        and (
        	length(ma.name) < 4
        	or substring(ma.name from 1 for 4) in (
        		{owned}
        	)
        	or (get_byte(ma.name, 0) >> 4) <> 0
        	or (get_byte(ma.name, 3) & 15) <> 0
        )\
        """
            .replace("{owned}", Cip68.OWNED_LABELS_SQL));

    return jdbcTemplate.query(
        """
        with page as materialized (
        	select ma.id, ma.policy, ma.name, ma.fingerprint
        	from multi_asset ma
        	where true
        """
            + String.join(" ", filters)
            + """

            	order by ma.policy, ma.name
            	limit 100
            ),
            agg as materialized (
            	select
            		page.id
            		,page.policy
            		,page.name
            		,page.fingerprint
            		,max(mtm.id) ma_mint_id
            		,max(mtm.id) filter (where mtm.quantity > 0) pos_mint_id
            		,sum(mtm.quantity) quantity
            	from page
            	join ma_tx_mint mtm on mtm.ident = page.id
            	group by page.id, page.policy, page.name, page.fingerprint
            	having sum(mtm.quantity) > 0
            )
            select
            	agg.ma_mint_id
            	,b.slot_no
            	,agg.policy ma_policy_id
            	,agg.name ma_name
            	,agg.fingerprint ma_fingerprint
            	,agg.quantity
            	,case
            		when length(agg.name) >= 4 and substring(agg.name from 1 for 4) in (
            			{owned}
            		) then ct_cip68_metadata(agg.policy, agg.name)
            	end cip68
            	,case
            		when length(agg.name) >= 4 and substring(agg.name from 1 for 4) in (
            			{owned}
            		) then null
            		else {cip25agg}
            	end cip25
            from agg
            join ma_tx_mint mtm on mtm.id = agg.ma_mint_id
            join tx on tx.id = mtm.tx_id
            join block b on b.id = tx.block_id
            left join ma_tx_mint mtm_pos on mtm_pos.id = agg.pos_mint_id
            left join tx_metadata tm on tm.tx_id = mtm_pos.tx_id and tm.key = 721
            order by agg.policy, agg.name
            """
                .replace("{owned}", Cip68.OWNED_LABELS_SQL)
                .replace("{cip25agg}", Cip68.cip25Sql("agg")),
        (rs, rowNum) -> toTokenListItem(rs, rs.getLong("ma_mint_id"), rs.getLong("slot_no")),
        filterParams.toArray());
  }

  public List<TokenListItem> getAddressTokenList(String addr) {

    OutputFilter filter = OutputFilter.of(addr);

    String query =
        String.format(
            """
            select
            	ma."policy" ma_policy_id
            	,ma.name ma_name
            	,max(ma.fingerprint) ma_fingerprint
            	,sum(mto.quantity) quantity
            	,ct_cip68_metadata(ma."policy", ma.name) cip68
            	,(select
            		{cip25}
            		from ma_tx_mint mtm
            		join tx_metadata tm on tm.tx_id=mtm.tx_id and tm."key"=721
            		where mtm.ident=max(mto.ident) and mtm.quantity>0
            		order by tm.id desc limit 1) cip25
            from tx_out txo
            %s
            join ma_tx_out mto on mto.tx_out_id=txo.id
            join multi_asset ma on ma.id=mto.ident
            where
            	txo.consumed_by_tx_id is null
            	and %s
            group by ma."policy", ma.name
            order by max(txo.id) desc
            """
                .replace("{cip25}", Cip68.cip25Sql("ma")),
            filter.join(),
            filter.where());
    return jdbcTemplate.query(
        query, (rs, rowNum) -> toTokenListItem(rs, null, null), filter.hash());
  }

  /** Minted less burned, straight from the chain */
  public long getTokenSupply(String policyId, String assetName) {
    Long supply =
        jdbcTemplate.queryForObject(
            """
            select coalesce(sum(mtm.quantity), 0)
            from ma_tx_mint mtm
            join multi_asset ma on ma.id = mtm.ident
            where ma."policy" = ? and ma.name = ?
            """,
            Long.class,
            HexBytes.decode(policyId),
            HexBytes.decode(assetName.trim()));
    return supply == null ? 0 : supply;
  }

  public TokenDetails getTokenDetails(String policyId, String assetName) {
    return getTokenDetails(policyId, assetName, null);
  }

  public TokenDetails getTokenDetails(String fingerprint) {
    return getTokenDetails(null, null, fingerprint);
  }

  private TokenDetails getTokenDetails(String policyId, String assetName, String fingerprint) {
    String query =
        """
        select
        	b.slot_no
        	,ma."policy" ma_policy_id
        	,ma.name ma_name
        	,ma.fingerprint
        	,ct_cip68_metadata(ma."policy", ma.name) cip68
        	,{cip25} cip25
        	,script.json ma_policy_script
        	,tx.hash tx_hash
        	,(select sum(quantity) from ma_tx_mint mtm_total where mtm_total.ident = mtm.ident) total_supply
        from ma_tx_mint mtm
        join multi_asset ma on ma.id = mtm.ident
        join tx on tx.id = mtm.tx_id
        join block b on b.id = tx.block_id
        left join tx_metadata tm on tm.tx_id = tx.id and tm.key=721
        join script on script.hash=ma."policy"
        where
        	%s
        	and mtm.quantity>0
        order by mtm.id desc
        limit 1
        """
            .replace("{cip25}", Cip68.cip25Sql("ma"));
    String whereClause;
    Object[] params;

    if (policyId != null && assetName != null) {
      whereClause = "ma.\"policy\"=? and ma.\"name\"=?";
      params =
          new Object[] {
            HexBytes.decode(policyId), HexBytes.decode((assetName == null ? "" : assetName.trim()))
          };
    } else if (fingerprint != null) {
      whereClause = "ma.\"fingerprint\"=?";
      params = new Object[] {fingerprint};
    } else {
      throw new IllegalArgumentException(
          "Either policyId and assetName or fingerprint must be provided");
    }

    try {
      return jdbcTemplate.queryForObject(
          String.format(query, whereClause), (rs, rowNum) -> toTokenDetails(rs), params);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /**
   * The royalties of a policy: the 777 metadata of the first mint of its token with the empty name
   * (CIP-27), or null if there is none. Old tokens name the rate "pct" and write the address as one
   * string instead of chunks. It sorts by "mtm.id + 0": sorted by the plain id, Postgres walks the whole
   * index of all mints for a policy with many tokens and takes seconds, instead of the few mints of this one token.
   */
  public PolicyRoyalties getPolicyRoyalties(String policyId) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select
          	coalesce(tm.json->>'rate', tm.json->>'pct') rate
          	,case when jsonb_typeof(tm.json->'addr') = 'array'
          		then (select string_agg(e.value, '' order by e.ordinality) from jsonb_array_elements_text(tm.json->'addr') with ordinality e)
          		else tm.json->>'addr' end address
          	,not exists (
          		select 1 from multi_asset ma_other
          		join ma_tx_mint mtm_other on mtm_other.ident = ma_other.id
          		where ma_other."policy" = ma."policy" and mtm_other.tx_id < mtm.tx_id
          	) first_mint
          from multi_asset ma
          join ma_tx_mint mtm on mtm.ident = ma.id
          join tx_metadata tm on tm.tx_id = mtm.tx_id and tm.key = 777
          where ma."policy" = ? and ma.name = ''::bytea and mtm.quantity > 0
          order by mtm.id + 0
          limit 1
          """,
          (rs, rowNum) ->
              new PolicyRoyalties(
                  rs.getString("rate"), rs.getString("address"), rs.getBoolean("first_mint")),
          HexBytes.decode(policyId));
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /**
   * The collection a policy registered with CIP-88: the 867 metadata of a transaction that minted
   * its token with the empty name, which only the owner of the policy can do (validation method 1,
   * the token as beacon). The registration has to name this policy and this token. Its scope is 0,
   * a native script as the standard defines it, or 1, which cardano-tools.io writes for a policy
   * that is a Plutus contract and for which the standard has no scope yet. Of several the one with
   * the highest nonce counts. Null if there is none or it has no name. Description and image are
   * written in pieces of 64 bytes, which are put together here.
   */
  public PolicyCollection getPolicyCollection(String policyId) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select
          	c.details ->> '0' name
          	,case jsonb_typeof(c.details -> '1')
          		when 'array' then (select string_agg(e.value, '' order by e.ordinality) from jsonb_array_elements_text(c.details -> '1') with ordinality e)
          		when 'string' then c.details ->> '1' end description
          	,case jsonb_typeof(c.details -> '2')
          		when 'array' then (select string_agg(e.value, '' order by e.ordinality) from jsonb_array_elements_text(c.details -> '2') with ordinality e)
          		when 'string' then c.details ->> '2' end image
          from multi_asset ma
          join ma_tx_mint mtm on mtm.ident = ma.id
          join tx_metadata tm on tm.tx_id = mtm.tx_id and tm.key = 867
          cross join lateral (select coalesce(tm.json #> '{1,6,25,1}', tm.json #> '{1,6,68,1}') details) c
          where ma."policy" = ? and ma.name = ''::bytea and mtm.quantity > 0
          	and tm.json #>> '{1,1,0}' in ('0', '1')
          	and tm.json #>> '{1,1,1}' = '0x' || encode(ma."policy", 'hex')
          	and tm.json #>> '{1,3,0}' = '1'
          	and tm.json #>> '{1,3,1,0}' = '0x' || encode(ma."policy", 'hex')
          	and tm.json #>> '{1,3,1,1}' in ('0x', '')
          	and jsonb_typeof(c.details -> '0') = 'string'
          order by case when tm.json #>> '{1,4}' ~ '^[0-9]{1,18}$' then (tm.json #>> '{1,4}')::bigint else -1 end desc, mtm.id desc
          limit 1
          """,
          (rs, rowNum) ->
              new PolicyCollection(
                  rs.getString("name"), rs.getString("description"), rs.getString("image")),
          HexBytes.decode(policyId));
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /**
   * Who holds a token, the largest holders first and at most {@code limit} of them, as ct_ma_owners
   * has it: the view is refreshed every hour, so a token that changed hands since is still with its
   * previous holder. Reading the unspent outputs instead walks every output the token was ever in,
   * which takes minutes for a token that is traded a lot.
   *
   * <p>The view adds up the tokens of a policy per holder. That is the token's own quantity for a
   * holder who has no other token of the policy; for the others the quantity is not known and given
   * as 0. The holders come in the order of what they hold of the policy.
   */
  public List<TokenHolder> getTokenHolders(String policyId, String assetName, int limit) {
    if (!materializedViews.isPopulated("ct_ma_owners")) {
      return List.of();
    }
    byte[] policy = HexBytes.decode(policyId);
    return jdbcTemplate.query(
        """
        select mo.address, case when cardinality(mo.maNames) = 1 then mo.quantity else 0 end quantity
        from ct_ma_owners mo
        where mo."policy"=? and ? = any(mo.maNames)
        order by mo.quantity desc, mo.address
        limit ?
        """,
        (rs, rowNum) -> new TokenHolder(rs.getString("address"), rs.getLong("quantity")),
        policy,
        assetName.toLowerCase(Locale.ROOT),
        limit);
  }

  public List<OwnerInfo> getOwners(String policyId) {
    if (!materializedViews.isPopulated("ct_ma_owners")) {
      return List.of();
    }
    return jdbcTemplate.query(
        """
        	select * from ct_ma_owners mo where mo.policy=?
        """,
        (rs, rowNum) -> {
          List<String> maNames = new ArrayList<>();
          ResultSet maNamesRs = rs.getArray("maNames").getResultSet();
          while (maNamesRs.next()) {
            maNames.add(maNamesRs.getString(2));
          }
          OwnerInfo ownerInfo =
              new OwnerInfo(rs.getString("address"), rs.getLong("quantity"), maNames);
          return ownerInfo;
        },
        HexBytes.decode(policyId));
  }

  public List<TokenDetails> getMints(String stakeAddress) {
    return jdbcTemplate.query(
        """
        	select
        		b.slot_no
        		,ma."policy" ma_policy_id
        		,ma.name ma_name
        		,ma.fingerprint
        		,c68.cip68
        		,{cip25} cip25
        		,script.json ma_policy_script
        		,tx.hash tx_hash
        		,(select sum(quantity) from ma_tx_mint mtm_total where mtm_total.ident = mtm.ident) total_supply
        	from ma_tx_mint mtm
        	join multi_asset ma ON ma.id=mtm.ident
        	join tx on tx.id=mtm.tx_id
        	join block b on b.id = tx.block_id
        	left join tx_metadata tm on tm.tx_id = tx.id and tm."key"=721
        	left join lateral (select ct_cip68_metadata(ma."policy", ma.name) cip68) c68 on true
        	join script on script.hash=ma."policy"
        	where exists (
        		select 1
        		from tx_out to2
        		join stake_address sa on sa.id=to2.stake_address_id
        		where to2.tx_id=mtm.tx_id
        			and sa.view=?
        	)
        	and mtm.quantity > 0
        	order by mtm.id desc
        """
            .replace("{cip25}", Cip68.cip25Sql("ma")),
        (rs, rowNum) -> toTokenDetails(rs),
        stakeAddress);
  }

  private static TokenListItem toTokenListItem(ResultSet rs, Long maMintId, Long slotNo)
      throws SQLException {
    String policyHex = HexBytes.encode(rs.getBytes("ma_policy_id"));
    String nameHex = HexBytes.encode(rs.getBytes("ma_name"));
    String cip68 = rs.getString("cip68");
    String cip25 = rs.getString("cip25");
    JsonNode metadata = TokenMetadata.resolve(cip68, cip25, policyHex, nameHex);
    return new TokenListItem(
        maMintId,
        slotNo,
        policyHex,
        nameHex,
        rs.getString("ma_fingerprint"),
        rs.getLong("quantity"),
        TokenMetadata.name(metadata, nameHex),
        TokenMetadata.image(metadata),
        standardOf(cip68, cip25));
  }

  private static TokenDetails toTokenDetails(ResultSet rs) throws SQLException {
    String policyHex = HexBytes.encode(rs.getBytes("ma_policy_id"));
    String nameHex = HexBytes.encode(rs.getBytes("ma_name"));
    String cip68 = rs.getString("cip68");
    String cip25 = rs.getString("cip25");
    JsonNode metadata = TokenMetadata.resolve(cip68, cip25, policyHex, nameHex);
    return new TokenDetails(
        rs.getLong("slot_no"),
        policyHex,
        nameHex,
        rs.getString("fingerprint"),
        metadata == null ? null : metadata.toString(),
        standardOf(cip68, cip25),
        rs.getString("ma_policy_script"),
        HexBytes.encode(rs.getBytes("tx_hash")),
        rs.getBigDecimal("total_supply").toBigInteger());
  }

  /** The standard the metadata of a token follows, 68 or 25, null without metadata. */
  private static Integer standardOf(String cip68, String cip25) {
    if (cip68 != null) {
      return 68;
    }
    return cip25 != null ? 25 : null;
  }
}
