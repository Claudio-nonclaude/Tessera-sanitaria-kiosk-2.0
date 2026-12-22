package it.example.tessera

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.widget.EditText
import net.sf.scuba.smartcards.CardService
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.jmrtd.PACEKeySpec
import org.jmrtd.PassportService
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import java.security.Security
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity(), NfcAdapter.ReaderCallback {

    private var nfc: NfcAdapter? = null
    private lateinit var tvNfc: TextView
    private lateinit var tvMsg: TextView
    private lateinit var tvCf: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btnCopy: Button
    private lateinit var btnNew: Button

    // CAN della CIE: null = modalità tessera sanitaria. Mai salvato su disco.
    @Volatile private var can: String? = null

    // Comandi APDU esattamente come testati con NFC Tools
    private val selDir = hex("00A40000021100")
    private val selFile = hex("00A40000021102")
    private val readAll = hex("00B00000FF")
    private val readCf = hex("00B0004510")

    // Codice fiscale (ammette omocodia)
    private val cfRegex = Regex("[A-Z]{6}[0-9LMNPQRSTUV]{2}[A-EHLMPRST][0-9LMNPQRSTUV]{2}[A-Z][0-9LMNPQRSTUV]{3}[A-Z]")

    private fun setCopyEnabled(on: Boolean) {
        btnCopy.isEnabled = on
        btnCopy.alpha = if (on) 1f else 0.4f
    }

    private fun setMsg(text: String, colorRes: Int) {
        tvMsg.text = text
        tvMsg.setTextColor(resources.getColor(colorRes, theme))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tvNfc = findViewById(R.id.tvNfc)
        tvMsg = findViewById(R.id.tvMsg)
        tvCf = findViewById(R.id.tvCf)
        progress = findViewById(R.id.progress)
        btnCopy = findViewById(R.id.btnCopy)
        btnNew = findViewById(R.id.btnNew)
        nfc = NfcAdapter.getDefaultAdapter(this)
        setCopyEnabled(false)

        // Il provider crittografico di Android non basta per PACE
        Security.removeProvider("BC")
        Security.insertProviderAt(BouncyCastleProvider(), 1)
        findViewById<Button>(R.id.btnCie).setOnClickListener { askCan() }

        btnCopy.setOnClickListener {
            val cf = tvCf.text.toString()
            if (cf.isNotEmpty()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("cf", cf)
                if (Build.VERSION.SDK_INT >= 33) {
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                }
                cm.setPrimaryClip(clip)
                Toast.makeText(this, "Copiato", Toast.LENGTH_SHORT).show()
            }
        }
        btnNew.setOnClickListener { reset() }
    }

    override fun onResume() {
        super.onResume()
        val a = nfc
        when {
            a == null -> {
                tvNfc.text = "NFC: NON disponibile su questo dispositivo"
                setMsg("NFC non disponibile", R.color.err)
            }
            !a.isEnabled -> {
                tvNfc.text = "NFC: DISATTIVATO (attivalo nelle impostazioni)"
                setMsg("Attiva l'NFC per leggere la tessera", R.color.warn)
            }
            else -> {
                tvNfc.text = "NFC: attivo"
                if (tvCf.text.isEmpty()) setMsg("Avvicina la tessera", R.color.text)
                a.enableReaderMode(
                    this, this,
                    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                    Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 1500) }
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        nfc?.disableReaderMode(this)
    }

    private fun askCan() {
        reset()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            textSize = 32f
            gravity = android.view.Gravity.CENTER
        }
        val d = AlertDialog.Builder(this)
            .setTitle("CAN: 6 cifre sul fronte della CIE")
            .setView(input)
            .setPositiveButton("OK", null)
            .setNegativeButton("Annulla", null)
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val v = input.text.toString()
            if (v.length != 6) {
                input.error = "Servono 6 cifre"
            } else {
                can = v
                setMsg("Appoggia la CIE e tienila ferma", R.color.primary)
                d.dismiss()
            }
        }
    }

    private fun readCie(iso: IsoDep, code: String): String? {
        iso.timeout = 10000
        val card = CardService.getInstance(iso)
        card.open()
        val service = PassportService(
            card, PassportService.NORMAL_MAX_TRANCEIVE_LENGTH,
            PassportService.DEFAULT_MAX_BLOCKSIZE, false, false
        )
        service.open()
        val access = CardAccessFile(
            service.getInputStream(PassportService.EF_CARD_ACCESS, PassportService.DEFAULT_MAX_BLOCKSIZE)
        )
        val info = access.securityInfos.filterIsInstance<PACEInfo>().first()
        service.doPACE(
            PACEKeySpec.createCANKey(code), info.objectIdentifier,
            PACEInfo.toParameterSpec(info.parameterId), info.parameterId
        )
        service.sendSelectApplet(true)
        // DG11 contiene il codice fiscale
        val dg11 = service.getInputStream(PassportService.EF_DG11, PassportService.DEFAULT_MAX_BLOCKSIZE)
        return findCf(dg11.readBytes())
    }

    private fun reset() {
        can = null
        tvCf.text = ""
        setCopyEnabled(false)
        progress.visibility = View.INVISIBLE
        setMsg("Avvicina la tessera", R.color.text)
    }

    // Chiamato su thread in background
    override fun onTagDiscovered(tag: Tag) {
        runOnUiThread {
            progress.visibility = View.VISIBLE
            setMsg("Lettura in corso... non muovere la tessera", R.color.primary)
            tvCf.text = ""
            setCopyEnabled(false)
        }
        var cf: String? = null
        var err: String? = null
        val iso = IsoDep.get(tag)
        val code = can
        if (iso == null) {
            err = "Tessera non compatibile (IsoDep assente)"
        } else if (code != null) {
            try {
                cf = readCie(iso, code)
                if (cf == null) err = "Codice fiscale non trovato sulla CIE"
            } catch (e: Exception) {
                err = "Lettura CIE fallita: controlla il CAN, premi LEGGI CIE e tieni ferma la carta"
            } finally {
                can = null
                try { iso.close() } catch (_: Exception) {}
            }
        } else {
            try {
                iso.connect()
                iso.timeout = 5000
                if (!ok(iso.transceive(selDir))) {
                    err = "Selezione directory fallita"
                } else if (!ok(iso.transceive(selFile))) {
                    err = "Selezione file fallita"
                } else {
                    val dump = iso.transceive(readAll)
                    val small = iso.transceive(readCf)
                    // 1) porzione specifica
                    if (ok(small)) cf = findCf(small.copyOf(small.size - 2))
                    // 2) ricerca nel dump completo
                    if (cf == null && ok(dump)) cf = findCf(dump.copyOf(dump.size - 2))
                    if (cf == null) err = "Codice fiscale non trovato nei dati letti"
                }
            } catch (e: Exception) {
                err = "Errore di comunicazione: rimetti la tessera e riprova"
            } finally {
                try { iso.close() } catch (_: Exception) {}
            }
        }
        runOnUiThread {
            progress.visibility = View.INVISIBLE
            if (cf != null) {
                tvCf.text = cf
                setCopyEnabled(true)
                setMsg("Lettura completata", R.color.ok)
            } else {
                setMsg(err ?: "Errore", R.color.err)
            }
        }
    }

    private fun ok(r: ByteArray) =
        r.size >= 2 && r[r.size - 2] == 0x90.toByte() && r[r.size - 1] == 0x00.toByte()

    private fun findCf(data: ByteArray): String? {
        val s = String(data, Charsets.ISO_8859_1).uppercase()
        return cfRegex.find(s)?.value
    }
}

private fun hex(s: String): ByteArray =
    ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
