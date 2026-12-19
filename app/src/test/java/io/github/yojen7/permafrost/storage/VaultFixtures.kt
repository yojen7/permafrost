package io.github.yojen7.permafrost.storage

import android.hardware.biometrics.BiometricPrompt
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.storage.AppData
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.DeviceKey
import io.github.yojen7.permafrost.core.storage.DeviceKeyException
import io.github.yojen7.permafrost.core.storage.KeyLostException
import io.github.yojen7.permafrost.core.storage.KeyRefusedException
import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultStore
import io.github.yojen7.permafrost.data.model.WalletMetadata
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The JVM stand-in for the secure element: HMAC-SHA256 keys in memory, under the two credential
 * aliases and the counter key KeystoreHmacKey names. Its state can be set, and it counts what is
 * done with it.
 */
class FakeDeviceKey : DeviceKey {
    private var active: Int? = null
    private val pair = arrayOfNulls<ByteArray>(2)
    private var counter: ByteArray? = null

    /** The keystore aliases this fake holds, named as KeystoreHmacKey names them. */
    val aliasSet: Set<String> get() = buildSet {
        pair.forEachIndexed { i, k -> if (k != null) add(PAIR_ALIASES[i]) }
        if (counter != null) add("permafrost.counter.v2")
    }

    /**
     * Fixed keys, for golden vectors: [keys] under the aliases in order (both, for a device set up
     * when setup made the pair), [counterKey], [active] selected.
     */
    fun install(keys: List<ByteArray>, counterKey: ByteArray, active: Int) {
        keys.forEachIndexed { i, k -> pair[i] = k.copyOf() }
        counter = counterKey.copyOf()
        this.active = active
    }

    override fun select(alias: Int) { require(alias in 0..1); active = alias }

    override fun create(alias: Int) {
        delete()
        creates++
        if (refuseCreate) throw KeyRefusedException("refused")
        pair[alias] = ByteArray(32).also { SecureRandom().nextBytes(it) }
        counter = ByteArray(32).also { SecureRandom().nextBytes(it) }
        select(alias)
    }

    var unavailable: DeviceKey.Unavailable? = null
    var missingCounter = false
    var onCounterTag: (() -> Unit)? = null
    override fun counterTag(header: ByteArray): ByteArray {
        onCounterTag?.invoke()
        val key = counter?.takeUnless { missingCounter } ?: throw io.github.yojen7.permafrost.core.storage.CounterKeyLostException()
        return hmac(key, header)
    }

    var refuseCreate = false
    var invalidated = false
    var failFinish = false
    var failDelete = false

    /**
     * Invalidated the way the Keystore key is: its alias stays, so [state] says PRESENT, and only
     * [begin] finds out (Mac.init throws KeyPermanentlyInvalidatedException). [invalidated] is the
     * form the interface allows but the real key never reports.
     */
    var invalidatedAtBegin = false

    /** state() and begin() throw what may pass (the Keystore not answering, say). */
    var failState = false
    var failBegin = false
    /** The selected credential key. */
    val key: ByteArray? get() = active?.let { pair[it] }

    val begun = AtomicInteger()
    val finished = AtomicInteger()
    val aborted = AtomicInteger()
    var creates = 0
    var deletes = 0

    /** Runs inside finish, before the result is computed. */
    var onFinish: (() -> Unit)? = null

    /** Runs inside delete, before the key goes. */
    var onDelete: (() -> Unit)? = null

    /** Runs inside state, before it answers. */
    var onState: (() -> Unit)? = null

    override fun unavailable() = unavailable

    override fun otherKeyPresent(): Boolean = active.let { a ->
        if (a == null) pair.any { it != null } else pair[1 - a] != null
    }

    override fun state(): DeviceKey.State {
        onState?.invoke()
        return when {
            failState -> throw DeviceKeyException("not answering (test)")
            key == null -> DeviceKey.State.ABSENT
            invalidated -> DeviceKey.State.INVALIDATED
            else -> DeviceKey.State.PRESENT
        }
    }

    override fun delete() {
        deletes++
        onDelete?.invoke()
        if (failDelete) throw DeviceKeyException("deletion refused (test)")
        pair.forEach { it?.fill(0) }
        pair.fill(null)
        active = null
        counter = null
        invalidated = false
        invalidatedAtBegin = false
    }

    /** Removes the key the way the platform does when the screen lock goes. */
    fun lose() {
        active?.let { pair[it] = null }
    }

    override fun begin(): DeviceKey.Operation {
        if (failBegin) throw DeviceKeyException("not answering (test)")
        val k = key ?: throw KeyLostException()
        if (invalidated || invalidatedAtBegin) throw KeyLostException()
        begun.incrementAndGet()
        return object : DeviceKey.Operation {
            override val cryptoObject: BiometricPrompt.CryptoObject? = null
            override fun finish(input: ByteArray): ByteArray {
                onFinish?.invoke()
                if (failFinish) throw DeviceKeyException("refused")
                finished.incrementAndGet()
                return hmac(k, input)
            }
            override fun abort() {
                aborted.incrementAndGet()
            }
        }
    }

    companion object {
        val PAIR_ALIASES = listOf("permafrost.device.v3.a", "permafrost.device.v3.b")

        fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    }
}

/** The credential prompt, answering as told. */
class FakePrompt : CredentialPrompt {
    val answers = ArrayDeque<CredentialPrompt.Result>()
    val subtitles = mutableListOf<String?>()
    var shown = 0

    /** Runs while the prompt "shows". */
    var during: (() -> Unit)? = null

    override suspend fun confirm(crypto: BiometricPrompt.CryptoObject?, subtitle: String?): CredentialPrompt.Result {
        shown++
        subtitles += subtitle
        during?.invoke()
        return answers.removeFirstOrNull() ?: CredentialPrompt.Result.CONFIRMED
    }
}

/** A vault over a temporary directory, with counting fakes and a small PBKDF2 iteration count. */
class TestVault(val dir: File, val iterations: Int = 1000, random: SecureRandom = SecureRandom()) {
    val key = FakeDeviceKey()
    val prompt = FakePrompt()
    val pbkdf2Calls = AtomicInteger()

    /** Runs as each PBKDF2 starts, on its thread: a test can hold it there. */
    @Volatile
    var beforePbkdf2: (() -> Unit)? = null

    /** Every PBKDF2 output, the arrays themselves: whoever got one must zero it. */
    val pbkdf2Outputs = CopyOnWriteArrayList<ByteArray>()
    val secrets = CopyOnWriteArrayList<Pair<String, ByteArray>>()

    /** Every password array PBKDF2 was given, the arrays themselves: the vault must zero each. */
    val pbkdf2Inputs = CopyOnWriteArrayList<CharArray>()

    /** Copies of every password array as PBKDF2 received it: proves the vault did not zero early. */
    val pbkdf2Snapshots = CopyOnWriteArrayList<CharArray>()
    val slotTrials = AtomicInteger()
    var onSlotTrial: ((ByteArray) -> Unit)? = null
    var deriveSlotKey: (ByteArray) -> ByteArray = VaultCrypto::slotKey
    var deriveCheckTag: (ByteArray) -> ByteArray = VaultCrypto::checkTag
    var appWipes = 0
    var failAppWipe = false
    var standInsMade = 0

    /** Runs as setup builds the duress stand-in wallet. */
    var onStandIn: (() -> Unit)? = null
    val file = File(dir, "vault")

    /** The counter in the file at each directory sync, in order (null: no file). */
    val syncedFailures = CopyOnWriteArrayList<Int?>()

    /** Makes every directory sync fail, after the rename it follows. */
    @Volatile
    var failSync = false

    val store = VaultStore(file) { d ->
        if (failSync) throw IOException("directory sync refused (test)")
        VaultStore.fsyncDirectory(d)
        syncedFailures += if (file.isFile) failures() else null
    }

    val vault = Vault(
        store = store,
        deviceKey = key,
        prompt = prompt,
        appData = AppData {
            appWipes++
            if (failAppWipe) throw IOException("Could not clear app data")
        },
        standInWallet = { standInsMade++; onStandIn?.invoke(); wallet("stand-in") },
        iterations = iterations,
        random = random,
        deriveSlotKey = { deriveSlotKey(it) },
        deriveCheckTag = { deriveCheckTag(it) },
        pbkdf2 = { password, salt, n ->
            pbkdf2Calls.incrementAndGet()
            pbkdf2Inputs += password
            pbkdf2Snapshots += password.copyOf()
            beforePbkdf2?.invoke()
            KeyDerivation.pbkdf2(password, salt, n).also { pbkdf2Outputs += it }
        },
        openSlot = { k, aad, slot ->
            slotTrials.incrementAndGet()
            onSlotTrial?.invoke(k)
            VaultCrypto.open(k, aad, slot)
        },
    )

    init {
        vault.observeSecret = { kind, bytes -> secrets += kind to bytes }
    }

    val sessions get() = vault.sessions

    fun bytes(): ByteArray = file.readBytes()

    fun failures(): Int = bytes()[VaultFile.HEADER_SIZE - 1].toInt() and 0xFF

    fun slotBytes(index: Int): ByteArray =
        bytes().copyOfRange(VaultFile.HEADER_SIZE + index * VaultFile.SLOT_SIZE, VaultFile.HEADER_SIZE + (index + 1) * VaultFile.SLOT_SIZE)

    /** Which slot [password] opens, computed here from the fake key: what the vault itself never says. */
    fun slotOf(password: String): Int? {
        val f = VaultFile.decode(bytes(), key) ?: return null
        val pre = KeyDerivation.pbkdf2(password.toCharArray(), f.salt, f.iterations)
        val slotKey = VaultCrypto.slotKey(FakeDeviceKey.hmac(key.key ?: return null, pre))
        return (0 until VaultFile.SLOTS).firstOrNull { VaultCrypto.open(slotKey, f.aad(it), f.slot(it)) != null }
    }

    /**
     * Seals [body] into the slot [password] opens, as the main vault's: how a body this app no longer
     * writes (a v1 JSON record, say) is put in a vault for the tests.
     */
    fun writeBody(password: String, body: ByteArray) {
        val f = VaultFile.decode(bytes(), key)!!
        val index = slotOf(password)!!
        val pre = KeyDerivation.pbkdf2(password.toCharArray(), f.salt, f.iterations)
        val slotKey = VaultCrypto.slotKey(FakeDeviceKey.hmac(key.key!!, pre))
        val payload = VaultCrypto.payload(Role.MAIN, body)!!
        file.writeBytes(f.withSlot(index, VaultCrypto.seal(slotKey, f.aad(index), payload)).encode(key))
    }

    fun resetCounts() {
        pbkdf2Calls.set(0)
        slotTrials.set(0)
        key.begun.set(0)
        key.finished.set(0)
        prompt.shown = 0
    }
}

// The vault takes passwords as CharArrays it zeroes; the tests name them as Strings and hand over a
// fresh copy each time
suspend fun Vault.setUp(main: String, decoy: String?, duress: String?, generation: Long): Vault.SetupResult =
    setUp(main.toCharArray(), decoy?.toCharArray(), duress?.toCharArray(), generation)

suspend fun Vault.unlock(password: String, generation: Long): Vault.UnlockResult = unlock(password.toCharArray(), generation)

fun VaultSession.checkPassword(password: String): Boolean = checkPassword(password.toCharArray())

suspend fun VaultSession.changePassword(old: String, new: String): ChangeResult =
    changePassword(old.toCharArray(), new.toCharArray())

const val MAIN = "test-main-pass-1"
const val DECOY = "test-decoy-pass-1"
const val DURESS = "test-duress-pass-1"
const val WRONG = "test-wrong-pass-1"

/** A made-up wallet record: the test mnemonic's entropy (all zero), in a new array each time. */
fun wallet(name: String, id: String = "id-$name"): StoredWallet = StoredWallet(
    ByteArray(16),
    WalletMetadata(
        id = id, name = name, derivationPath = "m/84'/0'/0'", masterFingerprint = "73c5da0a",
        hasPassphrase = false, createdAt = 1L
    )
)

/**
 * A session in memory holding [stored], or nothing: it reads while open and saves nothing. A test
 * that needs more overrides it.
 */
open class FakeSession(@Volatile var stored: StoredWallet? = null) : VaultSession {
    @Volatile var open = true
    override val isOpen get() = open
    override fun metadata(): WalletMetadata? = if (open) stored?.metadata else null
    override fun entropy(): ByteArray? = if (open) stored?.entropy?.copyOf() else null
    override fun hasWallet() = open && stored != null
    override fun saveWallet(wallet: StoredWallet) = false
    override fun updateMetadata(metadata: WalletMetadata) = false
    override fun deleteWallet() = false
    override fun checkPassword(password: CharArray) = false
    override suspend fun changePassword(old: CharArray, new: CharArray) = ChangeResult.Failed
    override fun close() {
        open = false
    }
}

/** A [FakeSession] holding [stored] whose read can be the last thing before a lock (MainActivity.onPause). */
class LockingSession(private val sessions: Sessions, stored: StoredWallet) : FakeSession(stored) {
    /** Locks right after the key is read. */
    var lockAfterRead = false
    /** Locks right after the wallet list (the metadata) is read. */
    var lockAfterList = false
    override fun metadata(): WalletMetadata? = super.metadata().also {
        if (lockAfterList) {
            lockAfterList = false
            sessions.close()
        }
    }
    override fun entropy(): ByteArray? = super.entropy().also {
        if (lockAfterRead) {
            lockAfterRead = false
            sessions.close()
        }
    }
}
