package de.peterspace.cardanodbsyncapi.rest;

import de.peterspace.cardanodbsyncapi.dto.AccountStatementRow;
import de.peterspace.cardanodbsyncapi.dto.DRepInfo;
import de.peterspace.cardanodbsyncapi.dto.EpochReward;
import de.peterspace.cardanodbsyncapi.dto.EpochStake;
import de.peterspace.cardanodbsyncapi.dto.GovernanceOverview;
import de.peterspace.cardanodbsyncapi.dto.HandleAddress;
import de.peterspace.cardanodbsyncapi.dto.LiquidityPool;
import de.peterspace.cardanodbsyncapi.dto.OwnerInfo;
import de.peterspace.cardanodbsyncapi.dto.PolicyCollection;
import de.peterspace.cardanodbsyncapi.dto.PolicyRoyalties;
import de.peterspace.cardanodbsyncapi.dto.PoolBlock;
import de.peterspace.cardanodbsyncapi.dto.PoolCheck;
import de.peterspace.cardanodbsyncapi.dto.PoolDelegator;
import de.peterspace.cardanodbsyncapi.dto.PoolEpoch;
import de.peterspace.cardanodbsyncapi.dto.PoolEpochFacts;
import de.peterspace.cardanodbsyncapi.dto.PoolInfo;
import de.peterspace.cardanodbsyncapi.dto.PoolPerformance;
import de.peterspace.cardanodbsyncapi.dto.ProtocolParams;
import de.peterspace.cardanodbsyncapi.dto.RetiredPool;
import de.peterspace.cardanodbsyncapi.dto.ReturnAddress;
import de.peterspace.cardanodbsyncapi.dto.ScriptOutput;
import de.peterspace.cardanodbsyncapi.dto.SlotBlock;
import de.peterspace.cardanodbsyncapi.dto.StakeAddress;
import de.peterspace.cardanodbsyncapi.dto.StakeCheck;
import de.peterspace.cardanodbsyncapi.dto.StakeHandle;
import de.peterspace.cardanodbsyncapi.dto.StakeReturnAddress;
import de.peterspace.cardanodbsyncapi.dto.StrandedDelegator;
import de.peterspace.cardanodbsyncapi.dto.TokenDetails;
import de.peterspace.cardanodbsyncapi.dto.TokenHolder;
import de.peterspace.cardanodbsyncapi.dto.TokenListItem;
import de.peterspace.cardanodbsyncapi.dto.TreasuryOverview;
import de.peterspace.cardanodbsyncapi.dto.TxOut;
import de.peterspace.cardanodbsyncapi.dto.Utxo;
import de.peterspace.cardanodbsyncapi.dto.WalletHandle;
import de.peterspace.cardanodbsyncapi.service.AddressService;
import de.peterspace.cardanodbsyncapi.service.ChainService;
import de.peterspace.cardanodbsyncapi.service.GovernanceService;
import de.peterspace.cardanodbsyncapi.service.HandleService;
import de.peterspace.cardanodbsyncapi.service.MinswapService;
import de.peterspace.cardanodbsyncapi.service.PoolService;
import de.peterspace.cardanodbsyncapi.service.ScriptService;
import de.peterspace.cardanodbsyncapi.service.StakeCheckService;
import de.peterspace.cardanodbsyncapi.service.TokenService;
import de.peterspace.cardanodbsyncapi.service.TreasuryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/")
public class RestHandler {

  private static final String SAMPLE_STAKE_ADDRESS =
      "stake1u9k8maputfwef7kjl6nvguupxcvllplpa967amss06fxwngzsj30w";
  private static final String SAMPLE_ADDRESS =
      "addr1qx8lsj4menq5s7w5f8jupm64n9d3aamvcppllujwse473636fhhttcg3x8kfhm6qqpvujfhgmu8jww3mfn49m3fkjssqhx0348";
  private static final String SAMPLE_POLICY_ID =
      "89267e9a35153a419e1b8ffa23e511ac39ea4e3b00452e9d500f2982";
  private static final String SAMPLE_ASSET_NAME = "436176616c6965724b696e67436861726c6573";
  private static final String SAMPLE_FINGERPRINT = "asset1r9v95ujk83kx90lr3g8cd0uqu5de3kqjptp7sm";
  private static final int MAX_STAKE_ADDRESSES = 10000;
  private static final String SAMPLE_POOL_ID =
      "pool180fejev4xgwe2y53ky0pxvgxr3wcvkweu6feq5mdljfzcsmtg6u";
  private final AddressService addressService;
  private final TokenService tokenService;
  private final HandleService handleService;
  private final PoolService poolService;
  private final ChainService chainService;
  private final MinswapService minswapService;
  private final StakeCheckService stakeCheckService;
  private final GovernanceService governanceService;
  private final ScriptService scriptService;
  private final TreasuryService treasuryService;

  @Operation(
      summary =
          "Unspent outputs at a script that hold a token of the script's own policy whose name starts with the prefix, with their inline datum. One row for the ADA of an output and one per token")
  @GetMapping(value = "/script/{scriptHash}/outputs")
  @Cacheable("getScriptOutputs")
  public List<ScriptOutput> getScriptOutputs(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String scriptHash,
      @Parameter(description = "Start of the token name as hex", example = "677270") @RequestParam
          String namePrefix) {
    return scriptService.getOutputs(scriptHash, namePrefix);
  }

  @Operation(
      summary =
          "Outputs of the first transaction that paid to a script, spent or not, with their inline datum")
  @GetMapping(value = "/script/{scriptHash}/firstOutputs")
  @Cacheable("getScriptFirstOutputs")
  public List<ScriptOutput> getScriptFirstOutputs(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String scriptHash) {
    return scriptService.getFirstOutputs(scriptHash);
  }

  @Operation(
      summary =
          "Names (hex) of all tokens ever minted under the policy of a script that start with the prefix, burned ones included")
  @GetMapping(value = "/script/{scriptHash}/mintedNames")
  @Cacheable("getScriptMintedNames")
  public List<String> getScriptMintedNames(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String scriptHash,
      @Parameter(description = "Start of the token name as hex", example = "000de140") @RequestParam
          String namePrefix) {
    return scriptService.getMintedNames(scriptHash, namePrefix);
  }

  @Operation(
      summary = "The protocol parameters of the current epoch that a transaction is built with")
  @GetMapping(value = "/protocolParams")
  @Cacheable("getProtocolParams")
  public ProtocolParams getProtocolParams() {
    return scriptService.getProtocolParams();
  }

  @Operation(summary = "The Plutus V3 cost model of the current epoch")
  @GetMapping(value = "/costModel/plutusV3")
  @Cacheable("getPlutusV3CostModel")
  public List<Long> getPlutusV3CostModel() {
    return scriptService.getPlutusV3CostModel();
  }

  @Operation(
      summary =
          "The treasury of Cardano: its balance per epoch and everything that was paid out of it, newest first")
  @GetMapping(value = "/treasury")
  @Cacheable("getTreasury")
  public TreasuryOverview getTreasury() {
    return treasuryService.getOverview();
  }

  @Operation(
      summary = "Active DReps with their name and the ADA delegated to them, the largest first")
  @GetMapping(value = "/dreps")
  @Cacheable("getDreps")
  public List<DRepInfo> getDreps() {
    return governanceService.getDreps();
  }

  @Operation(
      summary =
          "Open and recently closed governance actions with the votes cast, and how one DRep and one pool voted on each")
  @GetMapping(value = "/governance")
  @Cacheable("getGovernance")
  public GovernanceOverview getGovernance(
      @Parameter(example = "drep13d6sxkyz6st9h65qqrzd8ukpywhr8swe9f6357qntgjqye0gttd")
          @RequestParam(required = false)
          String drepId,
      @Parameter(example = SAMPLE_POOL_ID) @RequestParam(required = false) String poolHash) {
    return governanceService.getOverview(drepId, poolHash);
  }

  @Operation(
      summary =
          "Staking state of a stake address: registration, pool, DRep and withdrawable rewards. Empty for an unknown address")
  @GetMapping(value = "/{stakeAddress}/stakeCheck")
  @Cacheable("getStakeCheck")
  public StakeCheck getStakeCheck(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return stakeCheckService.getStakeCheck(stakeAddress);
  }

  @Operation(
      summary =
          "Staking rewards of a stake address for each of the last 12 epochs, by the epoch they were paid in, oldest first. 0 for an epoch without a payout")
  @GetMapping(value = "/{stakeAddress}/recentRewards")
  @Cacheable("getRecentRewards")
  public List<EpochReward> getRecentRewards(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return stakeCheckService.getRecentRewards(stakeAddress);
  }

  @Operation(
      summary =
          "Ids of the pools a stake address is an owner of, so that its ADA count as their pledge. Empty list for anybody else")
  @GetMapping(value = "/{stakeAddress}/ownedPools")
  @Cacheable("getOwnedPools")
  public List<String> getOwnedPools(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return stakeCheckService.getOwnedPools(stakeAddress);
  }

  @Operation(
      summary =
          "Pools that have retired or announced it and still have ADA delegated to them, the latest"
              + " retirement first. The ADA is what the stake addresses hold now, rewards not"
              + " withdrawn left out; updated every hour")
  @GetMapping(value = "/retiredPools")
  // not while the view is still being filled after a start
  @Cacheable(value = "getRetiredPools", unless = "#result.isEmpty()")
  public List<RetiredPool> getRetiredPools() {
    return poolService.getRetiredPools();
  }

  @Operation(
      summary =
          "Stake addresses still delegated to a pool that has retired or announced it, with the ADA"
              + " on them now, the largest first; updated every hour. Empty list for a pool"
              + " that is not retiring")
  @GetMapping(value = "/retiredPools/{poolHash}/delegators")
  @Cacheable("getStrandedDelegators")
  public List<EpochStake> getStrandedDelegators(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getStrandedDelegators(poolHash);
  }

  @Operation(
      summary =
          "Like /retiredPools/{poolHash}/delegators, with when each address last spent one of its"
              + " outputs, a transaction its owner signed")
  @GetMapping(value = "/retiredPools/{poolHash}/activity")
  @Cacheable(value = "getStrandedDelegatorActivity", unless = "#result.isEmpty()")
  public List<StrandedDelegator> getStrandedDelegatorActivity(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getStrandedDelegatorActivity(poolHash, 0);
  }

  @Operation(
      summary =
          "Stake addresses whose delegation a pool retirement cleared, with the ADA on them now and"
              + " when each last spent one of its outputs, the largest first. Of one pool, or of"
              + " all retired pools without poolHash: then at most 20000, so give a minAmount")
  @GetMapping(value = "/strandedDelegators")
  public List<StrandedDelegator> getStrandedDelegatorsOfPools(
      @Parameter(example = SAMPLE_POOL_ID) @RequestParam(required = false) String poolHash,
      @Parameter(description = "Least lovelace on the address", example = "1000000000")
          @RequestParam(required = false, defaultValue = "0")
          long minAmount) {
    return poolService.getStrandedDelegatorActivity(poolHash, Math.max(minAmount, 0));
  }

  @Operation(
      summary =
          "Stake addresses of the owners of a pool, whose ADA are its pledge. Empty list for an unknown pool")
  @GetMapping(value = "/pool/{poolHash}/owners")
  @Cacheable("getPoolOwners")
  public List<String> getPoolOwners(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getPoolOwners(poolHash);
  }

  @Operation(
      summary =
          "The stake addresses that delegate to a pool, with the ADA on them now and when each last"
              + " spent one of its outputs, the largest first, at most 3000. Can take half a minute"
              + " the first time")
  @GetMapping(value = "/pool/{poolHash}/delegators")
  @Cacheable(value = "getPoolDelegators", sync = true)
  public List<PoolDelegator> getPoolDelegators(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getPoolDelegators(poolHash);
  }

  @Operation(
      summary = "Fees, retirement, stake and saturation of a pool. Empty for an unknown pool")
  @GetMapping(value = "/pool/{poolHash}/check")
  @Cacheable("getPoolCheck")
  public PoolCheck getPoolCheck(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getPoolCheck(poolHash);
  }

  @Operation(
      summary =
          "Blocks and delegator returns of a pool over the last epochs, next to the network average")
  @GetMapping(value = "/pool/{poolHash}/performance")
  @Cacheable("getPoolPerformance")
  public PoolPerformance getPoolPerformance(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getPoolPerformance(poolHash);
  }

  @Operation(
      summary =
          "Blocks, stake and delegators of a pool in one epoch and the blocks its stake lets expect. Empty for an unknown pool")
  @GetMapping(value = "/pool/{poolHash}/epoch/{epoch}")
  @Cacheable("getPoolEpoch")
  public PoolEpoch getPoolEpoch(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash,
      @Parameter(example = "668") @PathVariable int epoch) {
    return poolService.getPoolEpoch(poolHash, epoch);
  }

  @Operation(
      summary =
          "The first block in or after a slot and the pool that made it. Empty while the chain has not reached the slot")
  @GetMapping(value = "/block/from/{slot}")
  @Cacheable("getBlockFrom")
  public SlotBlock getBlockFrom(@Parameter(example = "175000000") @PathVariable long slot) {
    return chainService.getBlockFrom(slot);
  }

  @Operation(
      summary =
          "The block a pool made last and what it carried. Empty for a pool that is unknown or has never made a block")
  @GetMapping(value = "/pool/{poolHash}/latestBlock")
  @Cacheable("getPoolLatestBlock")
  public PoolBlock getPoolLatestBlock(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash) {
    return poolService.getPoolLatestBlock(poolHash);
  }

  @Operation(
      summary =
          "Numbers around one epoch of a pool: what its blocks carried, its history and its place among the pools. Empty for an unknown pool")
  @GetMapping(value = "/pool/{poolHash}/epoch/{epoch}/facts")
  @Cacheable("getPoolEpochFacts")
  public PoolEpochFacts getPoolEpochFacts(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash,
      @Parameter(example = "668") @PathVariable int epoch) {
    return poolService.getPoolEpochFacts(poolHash, epoch);
  }

  @Operation(
      summary =
          "Pools that make blocks, are not retiring, take at most 1 % margin and the minimum fixed cost and hold 300 thousand to 30 million ADA")
  @GetMapping(value = "/poolAlternatives")
  @Cacheable("getPoolAlternatives")
  public List<PoolCheck> getPoolAlternatives() {
    return poolService.getPoolAlternatives();
  }

  @Operation(summary = "Find utxos of given address or stakeAddress including multi assets")
  @GetMapping(value = "/{address}/utxos")
  @Cacheable(value = "getUtxos", sync = true)
  public List<Utxo> getUtxos(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String address) {
    return addressService.getUtxos(address);
  }

  @Operation(
      summary =
          "Find the first known address with the same stake address, which should not be mangled")
  @GetMapping(value = "/{stakeAddress}/returnAddress")
  @Cacheable("getReturnAddress")
  public ReturnAddress getReturnAddress(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return addressService.getReturnAddress(stakeAddress);
  }

  @Operation(
      summary =
          "Find the first known address for many stake addresses at once, unknown stake addresses are omitted")
  @PostMapping(value = "/returnAddresses")
  public List<StakeReturnAddress> getReturnAddresses(@RequestBody List<String> stakeAddresses) {
    requireFewEnough(stakeAddresses);
    return addressService.getReturnAddresses(stakeAddresses);
  }

  @Operation(summary = "Find stakeAddress of address")
  @GetMapping(value = "/{address}/stakeAddress")
  @Cacheable("getStakeAddress")
  public StakeAddress getStakeAddress(
      @Parameter(example = SAMPLE_ADDRESS) @PathVariable String address) {
    return addressService.getStakeAddress(address);
  }

  @Operation(summary = "Find stakeAddress by stakeAddressHash")
  @GetMapping(value = "/stakeAddress/{stakeAddressHash}")
  @Cacheable("getStakeAddressByHash")
  public StakeAddress getStakeAddressByHash(
      @Parameter(example = "e1ddbe7a587e6bdd2674bf53fc093226bbd43af035f4ea07d781167966")
          @PathVariable
          String stakeAddressHash) {
    return addressService.getStakeAddressByHash(stakeAddressHash);
  }

  @Operation(summary = "Find stakeAddressHash by stakeAddress")
  @GetMapping(value = "/stakeHash/{stakeAddress}")
  @Cacheable("getStakeHashByAddress")
  public StakeAddress getStakeHashByAddress(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return addressService.getStakeHashByAddress(stakeAddress);
  }

  @Operation(
      summary =
          "Tokens with metadata in the order they were minted, the latest first, 100 at most. With afterMintid only newer mints, with beforeMintid only older ones")
  @GetMapping(value = "/tokenFeed")
  @Cacheable("getTokenFeed")
  public List<TokenListItem> getTokenFeed(
      @RequestParam(required = false) Long afterMintid,
      @RequestParam(required = false) Long beforeMintid) {
    return tokenService.getTokenFeed(afterMintid, beforeMintid);
  }

  @Operation(
      summary =
          "Tokens of a policy (policy id), one token (policyId.assetNameHex or its fingerprint) or a handle ($name), ordered by policy and name, 100 per page. after continues behind the token given as policyId.assetNameHex")
  @GetMapping(value = "/tokenSearch")
  @Cacheable("getTokenSearch")
  public List<TokenListItem> getTokenSearch(
      @Parameter(example = "$petergrossmann") @RequestParam String filter,
      @Parameter(example = SAMPLE_POLICY_ID + "." + SAMPLE_ASSET_NAME)
          @RequestParam(required = false)
          String after) {
    return tokenService.getTokenSearch(filter, after);
  }

  @Operation(summary = "Tokens an address or stake address holds, with their metadata")
  @GetMapping(value = "/{address}/token")
  @Cacheable("getAddressTokenList")
  public List<TokenListItem> getAddressTokenList(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String address) {
    return tokenService.getAddressTokenList(address);
  }

  @Operation(summary = "Get all transactions for an address or stakeAddress")
  @GetMapping(value = "/{address}/statement")
  @Cacheable("getStatement")
  public List<AccountStatementRow> getStatement(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String address) {
    return addressService.getStatement(address);
  }

  @Operation(
      summary =
          "Get all handles from a stakeAddress, the default one first and marked with default=true")
  @GetMapping(value = "/{stakeAddress}/handles")
  @Cacheable("getHandles")
  public List<WalletHandle> getHandles(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return handleService.getHandles(stakeAddress);
  }

  @Operation(
      summary =
          "Find one handle for many stake addresses at once, stake addresses without a handle are omitted")
  @PostMapping(value = "/handles")
  public List<StakeHandle> getHandlesOfStakeAddresses(@RequestBody List<String> stakeAddresses) {
    requireFewEnough(stakeAddresses);
    return handleService.getHandlesOfStakeAddresses(stakeAddresses);
  }

  @Operation(summary = "Get address for handle")
  @GetMapping(value = "/handles/{handle}")
  @Cacheable("getAddressByHandle")
  public HandleAddress getAddressByHandle(
      @Parameter(example = "petergrossmann") @PathVariable String handle) {
    return handleService.getAddressByHandle(handle);
  }

  @Operation(summary = "Get all minted tokens for a stakeAddress")
  @GetMapping(value = "/{stakeAddress}/mints")
  @Cacheable("getMints")
  public List<TokenDetails> getMints(
      @Parameter(example = SAMPLE_STAKE_ADDRESS) @PathVariable String stakeAddress) {
    return tokenService.getMints(stakeAddress);
  }

  @Operation(
      summary =
          "Mint, metadata, policy script and supply of a token by policy id and asset name (hex). Empty for an unknown token")
  @GetMapping(value = {"/token/{policyId}/{assetName}"})
  @Cacheable("getTokenDetails")
  public TokenDetails getTokenDetails(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId,
      @Parameter(example = SAMPLE_ASSET_NAME) @PathVariable String assetName) {
    return tokenService.getTokenDetails(policyId, assetName);
  }

  @Operation(
      summary =
          "How many of a token exist now: minted less burned, 0 for an unknown or burned token. Never"
              + " cached, for checks that must not act on an old answer, like minting one of a kind")
  @GetMapping(value = {"/token/{policyId}/{assetName}/supply"})
  public long getTokenSupply(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId,
      @Parameter(example = SAMPLE_ASSET_NAME) @PathVariable String assetName) {
    return tokenService.getTokenSupply(policyId, assetName);
  }

  @Operation(
      summary =
          "Get who holds a token, the largest holders first, 21 at most, values get updated every"
              + " hour. Outputs of one stake address count as one holder. The quantity is 0 for a"
              + " holder who has more than one token of the policy: it is not known per token"
              + " then")
  @GetMapping(value = {"/token/{policyId}/{assetName}/holders", "/token/{policyId}//holders"})
  @Cacheable("getTokenHolders")
  public List<TokenHolder> getTokenHolders(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId,
      @Parameter(example = SAMPLE_ASSET_NAME) @PathVariable(required = false) String assetName) {
    return tokenService.getTokenHolders(policyId, assetName == null ? "" : assetName, 21);
  }

  @Operation(
      summary =
          "Mint, metadata, policy script and supply of a token by fingerprint. Empty for an unknown token")
  @GetMapping(value = {"/token/{fingerprint}/"})
  @Cacheable("getTokenDetails")
  public TokenDetails getTokenDetails(
      @Parameter(example = SAMPLE_FINGERPRINT) @PathVariable String fingerprint) {
    return tokenService.getTokenDetails(fingerprint);
  }

  @Operation(summary = "Get the CIP-27 royalties of a policy, empty if it defines none")
  @GetMapping(value = "/policy/{policyId}/royalties")
  // a royalty token, once found, never changes: kept for a day. None is not kept, so that a new one shows at once; that answer is cheap
  @Cacheable(value = "getPolicyRoyalties", unless = "#result == null")
  public PolicyRoyalties getPolicyRoyalties(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId) {
    return tokenService.getPolicyRoyalties(policyId);
  }

  @Operation(
      summary = "Get the collection a policy registered on chain (CIP-88), empty if it did not")
  @GetMapping(value = "/policy/{policyId}/collection")
  @Cacheable("getPolicyCollection")
  public PolicyCollection getPolicyCollection(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId) {
    return tokenService.getPolicyCollection(policyId);
  }

  @Operation(summary = "Every pool with the ticker of its latest metadata, ordered by ticker")
  @GetMapping(value = "/poolList")
  @Cacheable("getPoolList")
  public List<PoolInfo> getPoolList() {
    return poolService.getPoolList();
  }

  @Operation(summary = "Stake addresses delegated to a pool in an epoch with their stake")
  @GetMapping(value = "/epochStake/{poolHash}/{epoch}")
  @Cacheable("getEpochStake")
  public List<EpochStake> getEpochStake(
      @Parameter(example = SAMPLE_POOL_ID) @PathVariable String poolHash,
      @Parameter(example = "432") @PathVariable int epoch) {
    return poolService.getEpochStake(poolHash, epoch);
  }

  @Operation(summary = "Get all token owners of a policyId, values get updated every hour")
  @GetMapping(value = "/policy/{policyId}/owners")
  @Cacheable("getOwners")
  public List<OwnerInfo> getOwners(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId) {
    return tokenService.getOwners(policyId);
  }

  @Operation(summary = "Get json metadata of tx")
  @GetMapping(value = "/transaction/{txId}/metadata")
  @Cacheable("getTransactionMetadata")
  public String getTransactionMetadata(
      @Parameter(example = "a6ca444bd39cb51c7e997a9cead4a8071e2f7e5d1579ac4194b6aaaba923bc58")
          @PathVariable
          String txId) {
    return chainService.getTransactionMetadata(txId);
  }

  @Operation(summary = "Get the outputs of a transaction with their ADA")
  @GetMapping(value = "/transaction/{txId}/outputs")
  @Cacheable("getTransactionOutputs")
  public List<TxOut> getTransactionOutputs(
      @Parameter(example = "a6ca444bd39cb51c7e997a9cead4a8071e2f7e5d1579ac4194b6aaaba923bc58")
          @PathVariable
          String txId) {
    return chainService.getTransactionOutputs(txId);
  }

  @Operation(summary = "Whether a transaction is on the chain")
  @GetMapping(value = "/transaction/{txId}/confirmed")
  @Cacheable("isTransactionConfirmed")
  public Boolean isTransactionConfirmed(
      @Parameter(example = "a6ca444bd39cb51c7e997a9cead4a8071e2f7e5d1579ac4194b6aaaba923bc58")
          @PathVariable
          String txId) {
    return chainService.isTransactionConfirmed(txId);
  }

  @Operation(summary = "Returns current tip of db")
  @GetMapping(value = "/tip")
  @Cacheable("getTip")
  public Long getTip() {
    return chainService.getTip();
  }

  @Operation(summary = "Get minswap pools for token")
  @GetMapping(value = "/minswap/{policyId}/{assetName}")
  @Cacheable("getMinswapPools")
  public List<LiquidityPool> getMinswapPools(
      @Parameter(example = SAMPLE_POLICY_ID) @PathVariable String policyId,
      @Parameter(example = SAMPLE_ASSET_NAME) @PathVariable String assetName) {
    return minswapService.getMinswapPools(policyId, assetName);
  }

  /**
   * Requests for many stake addresses at once are answered with one query, which has its limits.
   */
  private static void requireFewEnough(List<String> stakeAddresses) {
    if (stakeAddresses.size() > MAX_STAKE_ADDRESSES) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "At most " + MAX_STAKE_ADDRESSES + " stake addresses per request");
    }
  }
}
