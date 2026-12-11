package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.TreasuryEpoch;
import de.peterspace.cardanodbsyncapi.dto.TreasuryOverview;
import de.peterspace.cardanodbsyncapi.dto.TreasurySpending;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** The treasury of Cardano: its balance per epoch and what was paid out of it. */
@Service
@RequiredArgsConstructor
public class TreasuryService {

  private final JdbcTemplate jdbcTemplate;

  public TreasuryOverview getOverview() {
    List<TreasuryEpoch> history =
        jdbcTemplate.query(
            // one row per epoch; should a rollback ever leave two, the later one counts
            """
            select distinct on (epoch_no) epoch_no, treasury::bigint treasury
            from ada_pots order by epoch_no, id desc
            """,
            (rs, rowNum) -> new TreasuryEpoch(rs.getInt("epoch_no"), rs.getLong("treasury")));
    Long reserves =
        jdbcTemplate.queryForObject(
            "select reserves::bigint from ada_pots order by epoch_no desc, id desc limit 1",
            Long.class);
    List<TreasurySpending> spendings =
        jdbcTemplate.query(
            """
            -- withdrawals that were voted on: the ADA leaves the treasury when the action is enacted
            select 'vote' kind, gap.enacted_epoch epoch_no, extract(epoch from e.start_time)::bigint "time"
            	,w.amount, w.recipients, m.title, encode(tx.hash, 'hex') tx_hash, gap.index::int idx
            from gov_action_proposal gap
            join (
            	select gov_action_proposal_id, sum(amount)::bigint amount, count(distinct stake_address_id)::int recipients
            	from treasury_withdrawal group by gov_action_proposal_id) w on w.gov_action_proposal_id = gap.id
            join tx on tx.id = gap.tx_id
            join epoch e on e.no = gap.enacted_epoch
            left join lateral (
            	select btrim(d.title) title
            	from off_chain_vote_data o
            	join off_chain_vote_gov_action_data d on d.off_chain_vote_data_id = o.id
            	where o.voting_anchor_id = gap.voting_anchor_id and d.title is not null
            	order by o.id desc limit 1) m on true
            where gap.enacted_epoch is not null
            union all
            -- before governance was on chain the founding entities moved ADA out of the treasury themselves,
            -- to many addresses in batches of transactions: one row per epoch
            select 'transfer', b.epoch_no, extract(epoch from max(b.time))::bigint
            	,sum(t.amount)::bigint, count(distinct t.addr_id)::int, null
            	,case when count(distinct tx.id) = 1 then min(encode(tx.hash, 'hex')) end, null
            from treasury t
            join tx on tx.id = t.tx_id
            join block b on b.id = tx.block_id
            group by b.epoch_no
            having sum(t.amount) > 0
            order by 3 desc, 4 desc
            """,
            (rs, rowNum) ->
                new TreasurySpending(
                    rs.getString("kind"),
                    rs.getInt("epoch_no"),
                    rs.getLong("time"),
                    rs.getLong("amount"),
                    rs.getInt("recipients"),
                    rs.getString("title"),
                    rs.getString("tx_hash"),
                    (Integer) rs.getObject("idx")));
    TreasuryEpoch latest = history.get(history.size() - 1);
    return new TreasuryOverview(
        latest.getEpoch(), latest.getBalance(), reserves, spendings, history);
  }
}
