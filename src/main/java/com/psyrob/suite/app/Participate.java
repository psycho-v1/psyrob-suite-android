package com.psyrob.suite.app;

import com.psyrob.suite.core.Abi;
import com.psyrob.suite.core.Hex;
import com.psyrob.suite.core.Rpc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The PSYROB participation actions of explorer.psyrob.com, done from this wallet: register the miner address, lock PSY
 * for voting, approve NGOs in the election, and vouch for NGOs waiting for attestation. Reads use eth_call on the
 * PSYROB node and the explorer's /api/account; every write is a normal transaction that goes through TxConfirm.
 */
public final class Participate {
    public static final String MINER_REGISTRY = "0x7070000000000000000000000000000000000001";
    public static final String NGO_REGISTRY = "0x7070000000000000000000000000000000000002";
    public static final String ATTESTATION = "0x7070000000000000000000000000000000000003";
    public static final String VOTE_ESCROW = "0x7070000000000000000000000000000000000004";
    public static final String NGO_ELECTION = "0x7070000000000000000000000000000000000005";
    public static final String ROLE_ELECTION = "0x7070000000000000000000000000000000000006";
    public static final String NGO_REWARDS = "0x707000000000000000000000000000000000000a";
    public static final String FINALITY = "0x707000000000000000000000000000000000000b";
    public static final String PARAMS = "0x707000000000000000000000000000000000000e";

    /** NGORegistry record states. */
    public static final int NGO_NONE = 0, NGO_MINTED = 1, NGO_ATTESTED = 2, NGO_REJECTED = 3;

    private final WalletApi api;
    private static volatile Map<String, String> errorNames;

    public Participate(WalletApi api) { this.api = api; }

    private static final long CID = WalletData.PSYROB_CHAIN;

    // ---- reading

    private byte[] call(String to, byte[] data) throws Exception {
        String r = String.valueOf(api.rpc(CID, "eth_call", new JSONArray().put(new JSONObject().put("to", to).put("data", Hex.with0x(data))).put("latest")));
        return Hex.decode(r);
    }

    private static BigInteger w(byte[] b, int off) { return new BigInteger(1, Arrays.copyOfRange(b, off, off + 32)); }
    private static String addrAt(byte[] b, int off) { return Hex.with0x(Arrays.copyOfRange(b, off + 12, off + 32)); }
    private static byte[] a(String address) { return Abi.word(Hex.decode(address)); }
    private static byte[] u(long n) { return Abi.word(BigInteger.valueOf(n)); }

    /** Account state from the explorer: registered, mined, weeks, locked, balance, vouchRules, ballots, vouchesMade. */
    public JSONObject account(String address) throws Exception {
        return new JSONObject(Rpc.get(Settings.EXPLORER + "/api/account/" + address));
    }

    /** Locked PSY (wei) and the time until which it is held by open ballots (unix seconds). */
    public BigInteger locked(String me) throws Exception { return w(call(VOTE_ESCROW, Abi.call("locked(address)", a(me))), 0); }
    public long heldUntil(String me) throws Exception { return w(call(VOTE_ESCROW, Abi.call("heldUntil(address)", a(me))), 0).longValue(); }

    /** Name and country of an NGO record (NGORegistry.get). */
    public String[] ngo(String addr) {
        try {
            byte[] r = call(NGO_REGISTRY, Abi.call("get(address)", a(addr)));
            int base = w(r, 0).intValue();
            return new String[] { str(r, base, base + w(r, base).intValue()), str(r, base, base + w(r, base + 32).intValue()), w(r, base + 7 * 32).toString() };
        } catch (Exception e) { return new String[] { "", "", "0" }; }
    }

    private static String str(byte[] r, int base, int at) {
        int len = w(r, at).intValue();
        return new String(Arrays.copyOfRange(r, at + 32, at + 32 + len), StandardCharsets.UTF_8);
    }

    private static List<String> addrList(byte[] r) {
        int off = w(r, 0).intValue(), n = w(r, off).intValue();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(addrAt(r, off + 32 + 32 * i));
        return out;
    }

    /** NGO election rounds that are open now, newest first, with their candidates and this wallet's ballot state. */
    public JSONArray openRounds(String me) throws Exception {
        long count = w(call(NGO_ELECTION, Abi.call("roundCount()")), 0).longValue();
        long now = System.currentTimeMillis() / 1000;
        JSONArray out = new JSONArray();
        for (long id = count - 1; id >= 0 && id >= count - 4; id--) {
            byte[] r = call(NGO_ELECTION, Abi.call("getRound(uint256)", u(id)));
            long term = w(r, 0).longValue(), slot = w(r, 32).longValue(), opens = w(r, 64).longValue(), closes = w(r, 96).longValue();
            boolean finalized = w(r, 160).signum() != 0;
            if (finalized || now < opens || now > closes) continue;
            JSONObject round = new JSONObject().put("id", id).put("term", term).put("slot", slot).put("opens", opens).put("closes", closes)
                .put("seats", w(r, 128).longValue()).put("ballots", w(r, 192).longValue());
            JSONArray cands = new JSONArray();
            for (String c : addrList(call(NGO_ELECTION, Abi.call("candidates(uint256)", u(id))))) {
                String[] n = ngo(c);
                cands.put(new JSONObject().put("address", c).put("name", n[0]).put("country", n[1]));
            }
            round.put("candidates", cands);
            if (me != null) {
                round.put("voted", w(call(NGO_ELECTION, Abi.call("hasBallot(uint256,address)", u(id), a(me))), 0).signum() != 0);
                try { round.put("weight", w(call(NGO_ELECTION, Abi.call("ballotWeight(uint256,address)", u(id), a(me))), 0).toString()); } catch (Exception e) { round.put("weight", "0"); }
            }
            out.put(round);
        }
        return out;
    }

    /** NGOs with a minted record that still wait for attestation, with how many active vouches they have. */
    public JSONArray waitingNgos() throws Exception {
        long n = w(call(NGO_REGISTRY, Abi.call("ngoCount()")), 0).longValue();
        JSONArray out = new JSONArray();
        if (n == 0) return out;
        for (String addr : addrList(call(NGO_REGISTRY, Abi.call("list(uint256,uint256)", u(0), u(Math.min(n, 200)))))) {
            String[] g = ngo(addr);
            if (!"1".equals(g[2])) continue; // 1 = MINTED, not yet attested or rejected
            int vouches = 0;
            try {
                byte[] r = call(ATTESTATION, Abi.call("vouchesOf(address)", a(addr)));
                int off = w(r, 0).intValue(), len = w(r, off).intValue();
                for (int i = 0; i < len; i++) if (w(r, off + 32 + i * 128 + 96).signum() == 0) vouches++;
            } catch (Exception ignored) { }
            out.put(new JSONObject().put("address", addr).put("name", g[0]).put("country", g[1]).put("vouches", vouches));
        }
        return out;
    }

    // ---- NGO side

    /** A network parameter from the Params contract (for example "ngoMintFee"), or the fallback when it can't be read. */
    public BigInteger param(String key, BigInteger fallback) {
        try {
            byte[] k = new byte[32];
            byte[] b = key.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(b, 0, k, 0, Math.min(32, b.length));
            BigInteger v = w(call(PARAMS, Abi.call("get(bytes32)", k)), 0);
            return v.signum() > 0 ? v : fallback;
        } catch (Exception e) { return fallback; }
    }

    private BigInteger owedOn(String contract, String me) {
        try { return w(call(contract, Abi.call("owed(address)", a(me))), 0); } catch (Exception e) { return BigInteger.ZERO; }
    }

    private boolean flag(String contract, String sig, byte[]... args) {
        try { return w(call(contract, Abi.call(sig, args)), 0).signum() != 0; } catch (Exception e) { return false; }
    }

    private String strCall(String contract, String sig, byte[]... args) {
        try { byte[] r = call(contract, Abi.call(sig, args)); return str(r, 0, w(r, 0).intValue()); } catch (Exception e) { return ""; }
    }

    /**
     * Everything the NGO steps need about this wallet: mining, NGO-miner registration and name, the NGO record and its
     * vouches, election candidacy in the open rounds, whether it is elected, rewards to claim and payments owed.
     */
    public JSONObject ngoState(String me) throws Exception {
        JSONObject o = new JSONObject();
        o.put("mined", w(call(MINER_REGISTRY, Abi.call("minedTotal(address)", a(me))), 0).toString());
        o.put("registered", flag(MINER_REGISTRY, "isRegistered(address)", a(me)));
        o.put("minerName", strCall(MINER_REGISTRY, "ngoName(address)", a(me)));
        o.put("nameVerified", flag(MINER_REGISTRY, "ngoNameVerified(address)", a(me)));
        o.put("balance", Abi.uint(String.valueOf(api.rpc(CID, "eth_getBalance", new JSONArray().put(me).put("latest")))).toString());
        // the NGO record
        JSONObject rec = new JSONObject().put("status", 0);
        try {
            byte[] r = call(NGO_REGISTRY, Abi.call("get(address)", a(me)));
            int base = w(r, 0).intValue();
            rec.put("name", str(r, base, base + w(r, base).intValue()))
                .put("country", str(r, base, base + w(r, base + 32).intValue()))
                .put("registration", str(r, base, base + w(r, base + 64).intValue()))
                .put("dossierURI", str(r, base, base + w(r, base + 96).intValue()))
                .put("dossierHash", Hex.with0x(Arrays.copyOfRange(r, base + 128, base + 160)))
                .put("mintedAt", w(r, base + 160).longValue())
                .put("attestedAt", w(r, base + 192).longValue())
                .put("status", w(r, base + 224).intValue());
        } catch (Exception ignored) { }
        o.put("record", rec);
        int vouches = 0;
        try {
            byte[] r = call(ATTESTATION, Abi.call("vouchesOf(address)", a(me)));
            int off = w(r, 0).intValue(), len = w(r, off).intValue();
            for (int i = 0; i < len; i++) if (w(r, off + 32 + i * 128 + 96).signum() == 0) vouches++;
        } catch (Exception ignored) { }
        o.put("vouches", vouches);
        o.put("mintFee", param("ngoMintFee", new BigInteger("100000000000000000000")).toString());
        // election
        o.put("elected", flag(NGO_ELECTION, "isElected(address)", a(me)));
        long term = 0;
        try { term = w(call(NGO_ELECTION, Abi.call("currentTerm()")), 0).longValue(); } catch (Exception ignored) { }
        o.put("term", term);
        JSONArray rounds = new JSONArray();
        try {
            long count = w(call(NGO_ELECTION, Abi.call("roundCount()")), 0).longValue();
            long now = System.currentTimeMillis() / 1000;
            for (long id = count - 1; id >= 0 && id >= count - 4; id--) {
                byte[] r = call(NGO_ELECTION, Abi.call("getRound(uint256)", u(id)));
                long opens = w(r, 64).longValue(), closes = w(r, 96).longValue();
                boolean finalized = w(r, 160).signum() != 0;
                if (finalized || now > closes) continue;
                int cands = 0;
                try { cands = addrList(call(NGO_ELECTION, Abi.call("candidates(uint256)", u(id)))).size(); } catch (Exception ignored) { }
                rounds.put(new JSONObject().put("id", id).put("term", w(r, 0).longValue()).put("opens", opens).put("closes", closes)
                    .put("seats", w(r, 128).longValue()).put("candidates", cands)
                    .put("standing", flag(NGO_ELECTION, "isCandidate(uint256,address)", u(id), a(me))));
            }
        } catch (Exception ignored) { }
        o.put("rounds", rounds);
        // rewards for this and the last term
        JSONArray claims = new JSONArray();
        for (long t = term; t >= 1 && t >= term - 1; t--) {
            try {
                BigInteger c = w(call(NGO_REWARDS, Abi.call("claimable(uint256,address)", u(t), a(me))), 0);
                if (c.signum() > 0) claims.put(new JSONObject().put("term", t).put("amount", c.toString()));
            } catch (Exception ignored) { }
        }
        o.put("claims", claims);
        JSONArray owed = new JSONArray();
        String[][] payers = { { NGO_REGISTRY, "NGORegistry" }, { NGO_ELECTION, "NGOElection" }, { NGO_REWARDS, "NGORewards" }, { ATTESTATION, "Attestation" }, { MINER_REGISTRY, "MinerRegistry" }, { ROLE_ELECTION, "RoleElection" }, { FINALITY, "FinalityCommittee" } };
        for (String[] c : payers) {
            BigInteger v = owedOn(c[0], me);
            if (v.signum() > 0) owed.put(new JSONObject().put("contract", c[0]).put("label", c[1]).put("amount", v.toString()));
        }
        o.put("owed", owed);
        return o;
    }

    /** NGO names: letters, digits, spaces and . , & ' ( ) - only, as the explorer checks them. */
    public static boolean validNgoName(String n) {
        return n.length() >= 1 && n.length() <= 80 && !n.contains("  ")
            && n.matches("^[A-Za-z0-9](?:[A-Za-z0-9.,&'()\\- ]*[A-Za-z0-9).'])?$");
    }

    /** ABI encoding of arguments that may be strings (dynamic) or 32-byte words (static). */
    private static byte[] encode(String signature, Object... args) {
        java.io.ByteArrayOutputStream head = new java.io.ByteArrayOutputStream(), tail = new java.io.ByteArrayOutputStream();
        int headLen = 32 * args.length;
        for (Object arg : args) {
            if (arg instanceof String) {
                byte[] b = ((String) arg).getBytes(StandardCharsets.UTF_8);
                head.write(Abi.word(BigInteger.valueOf(headLen + tail.size())), 0, 32);
                tail.write(Abi.word(BigInteger.valueOf(b.length)), 0, 32);
                byte[] padded = new byte[(b.length + 31) / 32 * 32];
                System.arraycopy(b, 0, padded, 0, b.length);
                tail.write(padded, 0, padded.length);
            } else {
                byte[] wd = (byte[]) arg;
                head.write(wd, 0, 32);
            }
        }
        byte[] sel = Abi.selector(signature), h = head.toByteArray(), t = tail.toByteArray();
        byte[] out = new byte[4 + h.length + t.length];
        System.arraycopy(sel, 0, out, 0, 4);
        System.arraycopy(h, 0, out, 4, h.length);
        System.arraycopy(t, 0, out, 4 + h.length, t.length);
        return out;
    }

    public WalletApi.Pending prepareRegisterNgoMiner(String name, String description) throws Exception {
        if (!validNgoName(name)) throw new Exception(BN.get("BadName"));
        return prepare(MINER_REGISTRY, encode("registerNgoMiner(string,string)", name, description), BigInteger.ZERO,
            "Register " + name + " as an NGO miner (MinerRegistry.registerNgoMiner)", "MinerRegistry");
    }

    public WalletApi.Pending prepareMint(String name, String country, String registration, String uri, String hash, BigInteger fee) throws Exception {
        if (name.isEmpty() || country.isEmpty() || registration.isEmpty() || uri.isEmpty()) throw new Exception("Fill in the name, country, registration reference and dossier link.");
        byte[] h = dossierHash(hash);
        return prepare(NGO_REGISTRY, encode("mint(string,string,string,string,bytes32)", name, country, registration, uri, h), fee,
            "Mint the NGO record of " + name + "; the " + Abi.units(fee, 18) + " PSY fee is burned (NGORegistry.mint)", "NGORegistry");
    }

    public WalletApi.Pending prepareUpdateDossier(String uri, String hash) throws Exception {
        if (uri.isEmpty()) throw new Exception("Enter the link of the new dossier.");
        return prepare(NGO_REGISTRY, encode("updateDossier(string,bytes32)", uri, dossierHash(hash)), BigInteger.ZERO,
            "Publish a new dossier version (NGORegistry.updateDossier)", "NGORegistry");
    }

    private static byte[] dossierHash(String hash) throws Exception {
        String hh = hash.trim();
        if (!hh.matches("^(0x)?[0-9a-fA-F]{64}$")) throw new Exception("Choose the dossier file, or paste its SHA-256 hash (64 hex characters).");
        return Hex.decode(hh.startsWith("0x") ? hh : "0x" + hh);
    }

    public WalletApi.Pending prepareStand(long round) throws Exception {
        return prepare(NGO_ELECTION, Abi.call("stand(uint256)", u(round)), BigInteger.ZERO, "Stand in NGO election round " + round + " (NGOElection.stand)", "NGOElection");
    }

    public WalletApi.Pending prepareClaim(long term, BigInteger amount) throws Exception {
        return prepare(NGO_REWARDS, Abi.call("claim(uint256)", u(term)), BigInteger.ZERO,
            "Claim " + Abi.units(amount, 18) + " PSY NGO rewards for term " + term + " (NGORewards.claim)", "NGORewards");
    }

    public WalletApi.Pending prepareWithdrawOwed(String contract, String label, BigInteger amount) throws Exception {
        return prepare(contract, Abi.call("withdrawOwed()"), BigInteger.ZERO,
            "Collect " + Abi.units(amount, 18) + " PSY owed by " + label + " (withdrawOwed)", label);
    }

    // ---- writing

    public WalletApi.Pending prepareRegister() throws Exception {
        return prepare(MINER_REGISTRY, Abi.call("register(bytes32)", new byte[32]), BigInteger.ZERO, "Miner registration (MinerRegistry.register)", "MinerRegistry");
    }

    public WalletApi.Pending prepareLock(BigInteger wei) throws Exception {
        return prepare(VOTE_ESCROW, Abi.call("lock()"), wei, "Lock PSY for voting (VoteEscrow.lock)", "VoteEscrow");
    }

    public WalletApi.Pending prepareUnlock(BigInteger wei) throws Exception {
        return prepare(VOTE_ESCROW, Abi.call("unlock(uint256)", Abi.word(wei)), BigInteger.ZERO, "Unlock " + Abi.units(wei, 18) + " PSY (VoteEscrow.unlock)", "VoteEscrow");
    }

    /** NGOElection.vote(round, approved): the contract wants the wallets in increasing order without duplicates. */
    public WalletApi.Pending prepareVote(long round, List<String> approved) throws Exception {
        TreeSet<String> sorted = new TreeSet<>();
        for (String s : approved) sorted.add(s.toLowerCase(Locale.ROOT));
        if (sorted.isEmpty()) throw new Exception("Choose at least one NGO.");
        byte[][] words = new byte[3 + sorted.size()][];
        words[0] = u(round); words[1] = u(64); words[2] = u(sorted.size());
        int i = 3;
        for (String s : sorted) words[i++] = a(s);
        return prepare(NGO_ELECTION, Abi.call("vote(uint256,address[])", words), BigInteger.ZERO,
            "Approval vote for " + sorted.size() + " NGO(s) in round " + round + " (NGOElection.vote)", "NGOElection");
    }

    public WalletApi.Pending prepareVouch(String ngo, String name, BigInteger bond) throws Exception {
        return prepare(ATTESTATION, Abi.call("vouch(address)", a(ngo)), bond,
            (name.isEmpty() ? ngo : name) + ": vouch, locks " + Abi.units(bond, 18) + " PSY for one year (Attestation.vouch)", "Attestation");
    }

    private WalletApi.Pending prepare(String to, byte[] data, BigInteger value, String summary, String label) throws Exception {
        if (api.data.activeChain() != CID) throw new Exception("Switch to the PSYROB network first.");
        if (api.vault.watchOnly(api.vault.selected())) throw new Exception("This account is watch-only: it cannot send transactions.");
        String from = api.vault.address();
        JSONObject tx = new JSONObject().put("from", from).put("to", to).put("data", Hex.with0x(data)).put("value", "0x" + value.toString(16));
        // try it first, so the reason is explained in plain words before anything is signed
        try { api.rpc(CID, "eth_call", new JSONArray().put(tx).put("latest")); }
        catch (Exception e) { throw new Exception(explain(e.getMessage()) + " Nothing was sent."); }
        WalletApi.Pending p = new WalletApi.Pending();
        p.chainId = CID; p.account = api.vault.selected(); p.kind = "contract"; p.toText = label + " " + to;
        p.tx = api.build(CID, from, new JSONObject().put("to", to).put("data", Hex.with0x(data)).put("value", "0x" + value.toString(16)));
        p.summary = summary;
        p.amountText = value.signum() == 0 ? "0" : Abi.units(value, 18) + " PSY";
        return p;
    }

    // ---- errors in plain words

    private static final Map<String, String> BN = new HashMap<>();
    static {
        BN.put("NeverMined", "This address has not mined a blue block yet. Mine at least one block first.");
        BN.put("AlreadyRegistered", "This address is already registered. Nothing more to do.");
        BN.put("NotARegisteredMiner", "Register this wallet as a miner first.");
        BN.put("NotEligibleVoucher", "To vouch you must be a registered miner with enough blue blocks, and not an NGO or role holder.");
        BN.put("VoucherCannotBeNGO", "An NGO's wallet cannot vouch.");
        BN.put("AlreadyVouched", "You already vouched for this NGO.");
        BN.put("EnoughVouches", "This NGO already has five vouches.");
        BN.put("WrongBond", "The amount sent must equal the bond.");
        BN.put("NotOpen", "This round is not open now.");
        BN.put("AlreadyVoted", "You already voted in this round.");
        BN.put("NoVotingPower", "Lock PSY first (it counts from the next block).");
        BN.put("ApprovalsNotSorted", "The same candidate cannot be chosen twice.");
        BN.put("NotACandidate", "One of the chosen wallets is not a candidate in this round.");
        BN.put("RoleHolderCannotVote", "Role holders cannot vote while in office.");
        BN.put("Held", "PSY stays held until your open ballots close.");
        BN.put("NotEligible", "This wallet is not eligible.");
        BN.put("Paused", "This contract is paused for now.");
        BN.put("NetworkPaused", "The network is paused for now.");
        BN.put("RoleHolderCannotBeNGO", "A role holder cannot be an NGO.");
        BN.put("BadName", "Use letters, digits, spaces and . , & ' ( ) - only, starting with a letter or digit (up to 80 characters, no double spaces).");
        BN.put("NameTaken", "Another address already registered an NGO with this name, or one that differs only in capitals, punctuation, spaces, or 0 for o and 1 for l.");
        BN.put("AlreadyAnNGO", "This wallet already has an NGO record. Use 'Publish a new dossier version' instead.");
        BN.put("EmptyField", "A field is empty. Fill in the name, country, registration reference and dossier link.");
        BN.put("WrongFee", "The amount sent must equal the minting fee.");
        BN.put("NotAnNGO", "This wallet has no NGO record yet.");
        BN.put("NotMinted", "Mint the NGO record first.");
        BN.put("NotAttested", "The NGO is not attested yet: it needs five vouches and the challenge window to pass.");
        BN.put("AlreadyCandidate", "You already stand in this round.");
        BN.put("TermLimit", "This NGO reached the limit of consecutive terms.");
        BN.put("TooManyCandidates", "This round has the most candidates it allows.");
        BN.put("NothingToClaim", "There is nothing to claim yet.");
        BN.put("NothingToWithdraw", "Nothing is owed to this wallet.");
        BN.put("AlreadyClaimed", "Already claimed.");
        BN.put("NotRegistered", "Register this wallet as a miner first.");
        BN.put("NotElected", "This NGO is not elected.");
        BN.put("NotAnElectedNGO", "Only elected NGOs can do this.");
        BN.put("ChallengePending", "A challenge against this NGO is open. Wait for it to be decided.");
        BN.put("TooManyActiveVouches", "You reached the most vouches you can have at one time.");
    }

    /** Turns a node error (with the revert selector the node returns) into a sentence a person can act on. */
    public String explain(String msg) {
        String m = msg == null ? "" : msg;
        if (m.toLowerCase(Locale.ROOT).contains("insufficient funds")) return "Not enough PSY for the network fee and amount.";
        Matcher x = Pattern.compile("0x[0-9a-fA-F]{8}").matcher(m);
        if (x.find()) {
            String name = errorName(x.group().toLowerCase(Locale.ROOT));
            if (name != null) {
                String key = name.replaceFirst("\\(.*$", "");
                String bn = BN.get(key);
                return bn != null ? bn : "The contract refused this (" + key + ").";
            }
        }
        return "The contract refused this: " + m.replaceFirst("^eth_call: ", "");
    }

    private static String errorName(String selector) {
        Map<String, String> map = errorNames;
        if (map == null) {
            map = new HashMap<>();
            try {
                JSONObject e = new JSONObject(Rpc.get(Settings.EXPLORER + "/api/abi")).getJSONObject("_errors");
                for (java.util.Iterator<String> it = e.keys(); it.hasNext(); ) { String k = it.next(); map.put(k.toLowerCase(Locale.ROOT), e.getString(k)); }
                errorNames = map;
            } catch (Exception ignored) { }
            for (String k : BN.keySet()) map.put(Hex.with0x(Abi.selector(k + "()")), k + "()");
        }
        return map.get(selector);
    }
}
