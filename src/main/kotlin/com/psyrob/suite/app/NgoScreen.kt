package com.psyrob.suite.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.psyrob.suite.core.Abi
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Screenshot tests set this to show the NGO steps without a network. */
var ngoPreviewForTests: JSONObject? = null

private fun psyOf(wei: String?): String = try { fmtAmt(Abi.units(BigInteger(wei ?: "0"), 18)) } catch (_: Exception) { "–" }
private fun bigOf(s: String?): BigInteger = try { BigInteger(s ?: "0") } catch (_: Exception) { BigInteger.ZERO }
private val ngoDate = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())

/**
 * The NGO side of the Take part tab. One wallet is the NGO: it mines a block, registers as the NGO's miner, mints the
 * NGO record with its dossier hash, collects five vouches, stands in the election, then claims rewards. Each step shows
 * whether it is done and sends its transaction through the normal confirmation screen.
 */
@Composable
fun NgoPanel(m: Model, s: Snap) {
    val p = LocalPsy.current
    val me = s.address ?: return
    var reload by remember { mutableStateOf(0) }
    var st by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(me, reload) {
        err = null
        try { st = ngoPreviewForTests ?: m.io { Participate(m.api).ngoState(me) } }
        catch (e: Exception) { err = "Could not load: " + (e.message ?: e.toString()) }
    }

    fun send(a: Action, title: String, prep: (Participate) -> WalletApi.Pending) {
        a.run {
            note = null
            val hash = m.io { TxConfirm.run(m.act, m.api, prep(Participate(m.api)), title) }
            if (hash != null) {
                note = "Sent. This page updates by itself once it is in a block (usually under a minute)."
                m.assets = null
                m.launch { delay(8000); reload++; delay(20000); reload++ }
            }
        }
    }

    val o = st
    if (o == null) {
        PCard { if (err != null) { ErrText(err); LinkBtn("Try again", { reload++ }, icon = "refresh") } else Muted("Reading your NGO's details from the network…") }
        return
    }
    val mined = bigOf(o.optString("mined"))
    val registered = o.optBoolean("registered")
    val minerName = o.optString("minerName")
    val rec = o.optJSONObject("record") ?: JSONObject()
    val status = rec.optInt("status")
    val vouches = o.optInt("vouches")
    val balance = bigOf(o.optString("balance"))
    val fee = bigOf(o.optString("mintFee"))
    val elected = o.optBoolean("elected")
    val standing = o.optJSONArray("rounds")?.objects()?.any { it.optBoolean("standing") } == true

    PCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { CardTitle("Your Non-Governmental Organisation (NGO)") }
            LinkBtn("Refresh", { reload++ }, icon = "refresh")
        }
        Kv("NGO wallet", s.account.optString("name") + " · " + short(me))
        Kv("Name", rec.optString("name").ifEmpty { minerName.ifEmpty { "–" } })
        Kv("Record", when (status) { Participate.NGO_MINTED -> "Minted, waiting for vouches"; Participate.NGO_ATTESTED -> "Attested"; Participate.NGO_REJECTED -> "Rejected"; else -> "Not minted yet" })
        Kv("Vouches", "$vouches / 5")
        Kv("Election", if (elected) "Elected (term ${o.optLong("term")})" else if (standing) "Candidate" else "Not standing")
        Kv("Balance", psyOf(balance.toString()) + " PSY")
        Muted("Order: mine → register → publish and mint → attestation → election → rewards and finality.", Modifier.padding(top = 6.dp), size = 12)
        NoteBox("This wallet is the NGO's identity. If its key is lost, nothing can recover or reassign it and the NGO must start again with a new wallet. Keep at least two offline backups of the recovery phrase.", danger = true)
        if (note != null) { Spacer(Modifier.height(10.dp)); NoteBox(note!!) }
    }

    // 1. mine
    PCard {
        NgoStep(1, "Mine at least one blue block", mined.signum() > 0)
        if (mined.signum() > 0) Muted("This wallet has mined $mined blue block(s). Mining also gives it PSY for the fees (there is no airdrop).")
        else {
            Muted("Mine with this wallet until it finds a blue block. That gives it PSY for the network fees and the ${psyOf(fee.toString())} PSY minting fee.")
            Spacer(Modifier.height(10.dp))
            PButton("Go to mining", { m.tab("mine") }, kind = Kind.Ghost, icon = "mine")
        }
    }

    // 2. register NGO miner
    val regA = rememberAction()
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    PCard {
        NgoStep(2, "Register the NGO's miner", registered)
        if (registered) Muted(if (minerName.isNotEmpty()) "Registered as the miner of \"$minerName\" (${if (o.optBoolean("nameVerified")) "verified: attested NGO" else "unverified until attested"})." else "This wallet is registered as a miner.")
        else {
            Muted("One miner address per NGO. Use the NGO's real name: letters, digits, spaces and . , & ' ( ) - only. Names that differ only in capitals, punctuation, spaces, 0/o or 1/l count as the same name.")
            Field(name, { name = it }, label = "Name of the NGO", placeholder = "e.g. Clean Water Maldives")
            if (name.isNotEmpty() && !Participate.validNgoName(name.trim())) Text("This name has characters that are not allowed.", color = p.bad, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Field(desc, { desc = it }, label = "Short description (optional, recommended)", singleLine = false, minLines = 2)
            Spacer(Modifier.height(12.dp))
            PButton("Register NGO miner", { send(regA, "Register NGO miner") { it.prepareRegisterNgoMiner(name.trim(), desc.trim()) } },
                enabled = !s.watchOnly && mined.signum() > 0 && Participate.validNgoName(name.trim()), busy = regA.busy, busyText = "Checking", icon = "check")
            if (mined.signum() == 0) Muted("Mine a blue block first (step 1).", Modifier.padding(top = 6.dp), size = 12)
            ErrText(regA.err)
        }
    }

    // 3. publish and mint
    PCard {
        NgoStep(3, "Publish the dossier and mint the record", status >= Participate.NGO_MINTED)
        if (status >= Participate.NGO_MINTED) {
            Kv("Country", rec.optString("country"))
            Kv("Registration", rec.optString("registration"))
            Kv("Minted", if (rec.optLong("mintedAt") > 0) ngoDate.format(Date(rec.optLong("mintedAt") * 1000)) else "–")
            Text(rec.optString("dossierURI"), color = p.accent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            Muted("SHA-256 " + rec.optString("dossierHash"), size = 11)
            DossierUpdateForm(m, s) { a, uri, hash -> send(a, "Publish new dossier") { it.prepareUpdateDossier(uri, hash) } }
        } else {
            Muted("Put the NGO's dossier online (registration certificate, governing body, annual report, funders), for example on the NGO's website or IPFS. Then mint the record with the dossier's link and its SHA-256 fingerprint. The ${psyOf(fee.toString())} PSY minting fee is burned.")
            DossierForm(m, s, update = false, feeText = psyOf(fee.toString()), enabled = registered && balance >= fee, defaultName = minerName) { a, uri, hash, n, country, reg ->
                send(a, "Mint NGO record") { it.prepareMint(n, country, reg, uri, hash, fee) }
            }
            if (!registered) Muted("Register the NGO's miner first (step 2).", Modifier.padding(top = 6.dp), size = 12)
            else if (balance < fee) Muted("You need ${psyOf(fee.toString())} PSY plus a little for the fee; this wallet has ${psyOf(balance.toString())} PSY. Keep mining.", Modifier.padding(top = 6.dp), size = 12)
        }
    }

    // 4. attestation
    PCard {
        NgoStep(4, "Get five vouches (attestation)", status == Participate.NGO_ATTESTED)
        when (status) {
            Participate.NGO_ATTESTED -> Muted("Attested on ${ngoDate.format(Date(rec.optLong("attestedAt") * 1000))}. The NGO can now stand in the election.")
            Participate.NGO_REJECTED -> NoteBox("The record was rejected after a challenge. Read the case on the explorer's attestation page.", danger = true)
            else -> {
                Muted("Five different registered miners must vouch for the NGO. After the fifth vouch a 7-day challenge window runs; if nobody challenges successfully, the NGO is attested. Share your NGO address with miners you know, and ask them to vouch in PSYROB Suite (Take part → Vouch) or on the explorer.")
                Spacer(Modifier.height(8.dp))
                Text("$vouches of 5 vouches", fontWeight = FontWeight.Bold, color = if (vouches >= 5) p.ok else p.text, fontSize = 15.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PButton("Share", { shareText(m, "Please vouch for our NGO ${rec.optString("name")} on PSYROB (chain 87870). NGO address: $me\n${Settings.EXPLORER}/attestation") },
                        Modifier.weight(1f), kind = Kind.Ghost, icon = "share", enabled = status == Participate.NGO_MINTED)
                    PButton("Copy", { m.copy(me) }, Modifier.weight(1f), kind = Kind.Ghost, icon = "copy")
                }
            }
        }
        LinkBtn("Attestation page", { m.open(Settings.EXPLORER + "/attestation") }, icon = "external")
    }

    // 5. election
    PCard {
        NgoStep(5, "Stand in the NGO election", standing || elected)
        Muted("Attested NGOs stand for one of the 100 seats. Seats last one year. Users and miners approve candidates with their locked PSY; the NGOs with the most approval win.")
        val rounds = o.optJSONArray("rounds")?.objects() ?: emptyList()
        if (rounds.isEmpty()) Muted("No election round is open for candidates now. Check again later.", Modifier.padding(top = 8.dp))
        for (r in rounds) {
            val sa = rememberAction()
            Spacer(Modifier.height(8.dp)); Divider()
            Item("Round ${r.optLong("id")} · term ${r.optLong("term")}",
                "Closes ${ngoDate.format(Date(r.optLong("closes") * 1000))} · ${r.optLong("seats")} seats · ${r.optInt("candidates")} candidates",
                trailing = {
                    if (r.optBoolean("standing")) Badge("Standing", "ok")
                    else PButton("Stand", { send(sa, "Stand in election") { it.prepareStand(r.optLong("id")) } }, Modifier.width(100.dp),
                        enabled = !s.watchOnly && status == Participate.NGO_ATTESTED, busy = sa.busy, busyText = "…", height = 40.dp)
                })
            ErrText(sa.err)
        }
        LinkBtn("All election rounds", { m.open(Settings.EXPLORER + "/election-rounds") }, icon = "external")
    }

    // 6. after election
    PCard {
        NgoStep(6, "After election: rewards, roles and finality", false)
        Muted("Elected NGOs share 36% of all PSY through the NGO reward pool, paid per term. They also take part in finality (6 of the 21 committee seats are for NGOs) and elect the network's operational roles.")
        val claims = o.optJSONArray("claims")?.objects() ?: emptyList()
        val owed = o.optJSONArray("owed")?.objects() ?: emptyList()
        if (claims.isEmpty() && owed.isEmpty()) Muted(if (elected) "Nothing to claim right now. Rewards build up during the term." else "Rewards appear here once the NGO is elected.", Modifier.padding(top = 8.dp), size = 12)
        for (c in claims) {
            val ca = rememberAction()
            Item("Reward for term ${c.optLong("term")}", psyOf(c.optString("amount")) + " PSY", trailing = {
                PButton("Claim", { send(ca, "Claim NGO rewards") { it.prepareClaim(c.optLong("term"), bigOf(c.optString("amount"))) } }, Modifier.width(100.dp),
                    enabled = !s.watchOnly, busy = ca.busy, busyText = "…", height = 40.dp)
            })
            ErrText(ca.err)
        }
        for (w in owed) {
            val wa = rememberAction()
            Item("Owed by ${w.optString("label")}", psyOf(w.optString("amount")) + " PSY", trailing = {
                PButton("Collect", { send(wa, "Collect payment") { it.prepareWithdrawOwed(w.optString("contract"), w.optString("label"), bigOf(w.optString("amount"))) } },
                    Modifier.width(100.dp), enabled = !s.watchOnly, busy = wa.busy, busyText = "…", height = 40.dp)
            })
            ErrText(wa.err)
        }
        Spacer(Modifier.height(6.dp))
        LinkBtn("Finality committee", { m.open(Settings.EXPLORER + "/committee") }, icon = "external")
        LinkBtn("Operational roles", { m.open(Settings.EXPLORER + "/roles") }, icon = "external")
        LinkBtn("Governance proposals", { m.open(Settings.EXPLORER + "/governance") }, icon = "external")
        LinkBtn("All NGOs", { m.open(Settings.EXPLORER + "/ngos") }, icon = "external")
        LinkBtn("NGO guide", { m.go("guide", mapOf("section" to "ngos")) }, icon = "info")
    }
}

private fun shareText(m: Model, text: String) {
    try {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
        m.act.startActivity(android.content.Intent.createChooser(i, "Share NGO address"))
    } catch (_: Exception) { }
}

@Composable
private fun NgoStep(n: Int, title: String, done: Boolean) {
    val p = LocalPsy.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        Text(if (done) "✓" else n.toString(), color = if (done) p.ok else p.accent, fontWeight = FontWeight.Bold, fontSize = 16.sp,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).padding(end = 10.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.weight(1f))
        if (done) Badge("Done", "ok")
    }
}

/** SHA-256 of a file the user picks, as 0x-hex; read in chunks so large PDFs don't fill memory. */
private fun sha256Of(m: Model, uri: android.net.Uri): String {
    val md = MessageDigest.getInstance("SHA-256")
    m.act.contentResolver.openInputStream(uri)!!.use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return "0x" + md.digest().joinToString("") { "%02x".format(it) }
}

@Composable
private fun DossierForm(
    m: Model, s: Snap, update: Boolean, feeText: String = "", enabled: Boolean = true, defaultName: String = "",
    onSend: (Action, String, String, String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    var country by remember { mutableStateOf("") }
    var reg by remember { mutableStateOf("") }
    var uri by remember { mutableStateOf("") }
    var hash by remember { mutableStateOf("") }
    var fileNote by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(!update) }
    val a = rememberAction()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) m.launch {
            fileNote = "Reading the file…"
            fileNote = try { hash = m.io { sha256Of(m, u) }; "Fingerprint taken from the chosen file." } catch (e: Exception) { "Could not read the file: " + e.message }
        }
    }
    if (update && !open) { LinkBtn("Publish a new dossier version", { open = true }, icon = "edit"); return }
    if (!update) {
        Field(name, { name = it }, label = "Name (as registered in step 2)")
        Field(country, { country = it }, label = "Country", placeholder = "e.g. Maldives")
        Field(reg, { reg = it }, label = "Legal registration reference", placeholder = "e.g. registration number")
    }
    Field(uri, { uri = it.trim() }, label = "Dossier link", placeholder = "https://… or ipfs://…")
    Field(hash, { hash = it.trim() }, label = "Dossier SHA-256", placeholder = "Choose the file below or paste 0x…", mono = true)
    Spacer(Modifier.height(8.dp))
    PButton("Choose dossier file", { picker.launch(arrayOf("*/*")) }, kind = Kind.Ghost, icon = "download")
    if (fileNote != null) Muted(fileNote!!, Modifier.padding(top = 4.dp), size = 12)
    Spacer(Modifier.height(12.dp))
    PButton(if (update) "Publish new dossier" else "Mint NGO record ($feeText PSY fee)", {
        onSend(a, uri, hash, name.trim(), country.trim(), reg.trim())
    }, enabled = enabled && !s.watchOnly && uri.isNotEmpty() && hash.isNotEmpty(), busy = a.busy, busyText = "Checking", icon = "check")
    ErrText(a.err)
}

@Composable
private fun DossierUpdateForm(m: Model, s: Snap, onSend: (Action, String, String) -> Unit) =
    DossierForm(m, s, update = true) { a, uri, hash, _, _, _ -> onSend(a, uri, hash) }
