package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.Rom
import com.kgr.q25toolbox.core.RomProfile
import com.kgr.q25toolbox.core.RootShell
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

object HotfixController {

    private const val PREFS = "q25_hotfixes"
    const val HOTFIXES_DIR = "/data/adb/q25_hotfixes"
    private const val BOOT_SCRIPT = "/data/adb/service.d/q25_hotfixes_boot.sh"

    // Bluetooth Audio constants
    private const val MTK_AUDIO_HAL = "/vendor/lib/hw/android.hardware.audio@7.0-impl-mediatek.so"
    private const val BT_AUDIO_TARGET = "/vendor/lib/hw/audio.bluetooth.default.so"
    private const val BT_AUDIO_PATCHED = "$HOTFIXES_DIR/audio.bluetooth.default.so"

    // KeyMint / TrickyStore constants
    private const val TRUSTKERNEL_KEYMINT_BIN = "/vendor/bin/hw/android.hardware.security.keymint-service.trustkernel"
    private val TEE_CANDIDATE_PATHS = listOf(
        "/data/adb/modules/tricky_store/tee_classes.dex",
        "/data/adb/modules/always_strong/tee_classes.dex"
    )

    fun getAlwaysStrongTeePath(): String {
        return TEE_CANDIDATE_PATHS.firstOrNull { AssetInstaller.fileExists(it) }
            ?: "/data/adb/modules/tricky_store/tee_classes.dex"
    }

    /**
     * One AlwaysStrong engine build: the stock `tee_classes.dex` of the releases that ship it, the patched dex made
     * for it and the stock dex to restore. A patched dex is a complete replacement built on exactly one
     * TEESimulator-RS version, so it is only ever written over the build it was made for.
     */
    private class TeeBuild(
        val id: String,
        val label: String,
        val stockMd5s: Set<String>,
        val patchedMd5: String,
        val patchedAsset: String,
        val stockAsset: String,
        /** MD5s of earlier patched dexes of this build, replaced when the patch is enabled again. */
        val oldPatchedMd5s: Set<String> = emptySet()
    ) {
        val patchedPath get() = "$HOTFIXES_DIR/tee_classes.$id.patched.dex"
        val stockPath get() = "$HOTFIXES_DIR/tee_classes.$id.stock.dex"
    }

    private val TEE_BUILDS = listOf(
        TeeBuild(
            id = "v104", label = "v1.0.4 / v1.0.5",
            stockMd5s = setOf("249fdbecbcb478b1602d0b40ca0c2fb5", "146ba38a3db4d7db45609aed64dded67"),
            patchedMd5 = "a9aaae56ab3ee5a68e23fe5af5728a5d",
            patchedAsset = "hotfixes/keymint/tee_classes.patched.dex",
            stockAsset = "hotfixes/keymint/tee_classes.stock.dex",
            oldPatchedMd5s = setOf("57f27e8a33483e94e4088fd2546383ec")
        ),
        TeeBuild(
            id = "v106", label = "v1.0.6",
            stockMd5s = setOf("919df59f234fce113896f9913cb9d8e9"),
            patchedMd5 = "301f387fe45957b58716a03cdb962665",
            patchedAsset = "hotfixes/keymint/tee_classes.v106.patched.dex",
            stockAsset = "hotfixes/keymint/tee_classes.v106.stock.dex"
        ),
        TeeBuild(
            id = "v1061", label = "v1.0.6.1",
            stockMd5s = setOf("8ef680abdfb12dfda23fe1a92e37f4a2"),
            patchedMd5 = "574204e2201aff29caed66afe44334ce",
            patchedAsset = "hotfixes/keymint/tee_classes.v1061.patched.dex",
            stockAsset = "hotfixes/keymint/tee_classes.v1061.stock.dex"
        )
    )

    /** AlwaysStrong releases the patch exists for, as shown to the user. */
    val SUPPORTED_ALWAYS_STRONG_VERSIONS: String get() = TEE_BUILDS.joinToString(" / ") { it.label }

    /** The build an installed `tee_classes.dex` belongs to (stock, patched or an earlier patch of ours), or null. */
    private fun teeBuildFor(md5: String): TeeBuild? = TEE_BUILDS.firstOrNull {
        md5 in it.stockMd5s || md5 == it.patchedMd5 || md5 in it.oldPatchedMd5s
    }

    private fun installTeePatchedFiles(context: Context) {
        RootShell.run("mkdir -p '$HOTFIXES_DIR'")
        TEE_BUILDS.forEach { AssetInstaller.installAsset(context, it.patchedAsset, it.patchedPath, "644") }
    }

    private const val TEST_EC_P8_BASE64 =
        "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgTvItbjAuWQHPHOpeo5sHK78yFxjT3KK9M0WQL8+oYouhRANCAAR+kG/qdyPLITmiEeFgZgrhnlozqPyNS/F95Cyv+RNhRawoLSegfOgD/FyExwsG1oC3vsDxaInKbbIpR5xJ1s9f"

    private const val TEST_EC_CERT_BASE64 =
        "MIIBczCCARmgAwIBAgIUDzTvNKV90lCVwmSRBpusmQiZW7IwCgYIKoZIzj0EAwIwDzENMAsGA1UEAwwEdGVzdDAeFw0yNjEwMTQxMjA5NTVaFw0yNzEwMTQxMjA5NTVaMA8xDTALBgNVBAMMBHRlc3QwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAR+kG/qdyPLITmiEeFgZgrhnlozqPyNS/F95Cyv+RNhRawoLSegfOgD/FyExwsG1oC3vsDxaInKbbIpR5xJ1s9fo1MwUTAdBgNVHQ4EFgQU3v5C4YiBSwByZGRH9y2F30f6i7cwHwYDVR0jBBgwFoAU3v5C4YiBSwByZGRH9y2F30f6i7cwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNIADBFAiEAqTjT2/9n8GzNanro1p3c0SKG1eeeGJtTLluVP5HweNECIDj9a2GHNG6z5pDVCWG+ehUHLuj5WTx2eG7/hf9wQkqv"

    /**
     * Probes whether the device's KeyMint / KeyStore can import PKCS#8 asymmetric keys.
     * TrustKernel's keymint-service fails with -38 (INVALID_ARGUMENT) when importing
     * PKCS#8 keys, which breaks Curve, Google Wallet, and other apps unless patched.
     *
     * Returns true if import succeeded (or already patched/working natively),
     * false if it failed due to the TrustKernel bug.
     */
    fun probeKeyMintPkcs8Import(): Boolean {
        val alias = "q25_probe_pkcs8"
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val p8Bytes = Base64.decode(TEST_EC_P8_BASE64, Base64.DEFAULT)
            val certBytes = Base64.decode(TEST_EC_CERT_BASE64, Base64.DEFAULT)
            val k = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(p8Bytes))
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certBytes))
            ks.setKeyEntry(alias, k, null, arrayOf(cert))
            try { ks.deleteEntry(alias) } catch (_: Throwable) {}
            true
        } catch (e: Throwable) {
            Log.d("HotfixController", "KeyMint PKCS8 import probe failed (TrustKernel -38 or similar): ${e.message}")
            false
        }
    }

    private fun extractKeyStoreExceptionCode(t: Throwable): Int? {
        var curr: Throwable? = t
        while (curr != null) {
            if (curr.javaClass.name == "android.security.KeyStoreException") {
                try {
                    val method = curr.javaClass.getMethod("getNumericErrorCode")
                    return (method.invoke(curr) as? Number)?.toInt()
                } catch (_: Throwable) {}
                try {
                    val method = curr.javaClass.getMethod("getErrorCode")
                    return (method.invoke(curr) as? Number)?.toInt()
                } catch (_: Throwable) {}
            }
            val msg = curr.message
            if (msg != null) {
                val match = Regex("""(?:code\s*=?\s*|error\s*=?\s*|\()(-?\d+)\)?""", RegexOption.IGNORE_CASE).find(msg)
                if (match != null) {
                    val code = match.groupValues[1].toIntOrNull()
                    if (code != null) return code
                }
            }
            curr = curr.cause
        }
        return null
    }

    /**
     * Probes whether TrustKernel KeyMint properly enforces RSA-OAEP MGF1 digests.
     * On unpatched TrustKernel (or with older TEE patches), when a key only authorizes
     * SHA-256 MGF1, default SHA-1 is mistakenly accepted or explicit incompatible digests
     * (e.g. SHA-224) fail with -13 (INCOMPATIBLE_DIGEST) instead of -78 (INCOMPATIBLE_MGF_DIGEST),
     * causing Duck Detector and crypto compliance checks to flag hardware KeyMint failure.
     *
     * Returns true if RSA-OAEP MGF1 handling is compliant / fixed, false if the bug is present.
     */
    fun probeKeyMintRsaOaep(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alias = "q25_probe_oaep_mgf1"
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            try { ks.deleteEntry(alias) } catch (_: Throwable) {}

            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_DECRYPT)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .setBlockModes(KeyProperties.BLOCK_MODE_ECB)

            try {
                val method = builder.javaClass.getMethod("setMgf1Digests", Array<String>::class.java)
                method.invoke(builder, arrayOf(KeyProperties.DIGEST_SHA256))
            } catch (_: Throwable) {}

            val spec = builder.build()
            kpg.initialize(spec as java.security.spec.AlgorithmParameterSpec)
            val kp = kpg.generateKeyPair()

            val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            val oaepSpec = OAEPParameterSpec(
                "SHA-256",
                "MGF1",
                MGF1ParameterSpec.SHA224,
                PSource.PSpecified.DEFAULT
            )
            val passed =
                try {
                    cipher.init(Cipher.DECRYPT_MODE, kp.private, oaepSpec)
                    false
                } catch (e: Throwable) {
                    val errorCode = extractKeyStoreExceptionCode(e)
                    errorCode == -78
                } finally {
                    try { ks.deleteEntry(alias) } catch (_: Throwable) {}
                }
            passed
        } catch (e: Throwable) {
            Log.d("HotfixController", "KeyMint RSA-OAEP probe error: ${e.message}")
            false
        }
    }

    fun probeKeyMintHasBugs(): Boolean {
        return !probeKeyMintPkcs8Import() || !probeKeyMintRsaOaep()
    }

    // Vector dex2oat constants
    private const val KSUD = "/data/adb/ksud"
    private const val VECTOR_DIR = "/data/adb/modules/zygisk_vector"
    private const val DEX2OAT_32 = "/apex/com.android.art/bin/dex2oat32"
    private const val DEX2OAT_64 = "/apex/com.android.art/bin/dex2oat64"
    private const val VECTOR_DEX2OAT_32 = "$VECTOR_DIR/bin/dex2oat32"
    private const val VECTOR_DEX2OAT_64 = "$VECTOR_DIR/bin/dex2oat64"

    private const val VECTOR_SCRIPT = "$HOTFIXES_DIR/dex2oat_hide.sh"

    fun isVectorInstalled(): Boolean {
        return AssetInstaller.fileExists(VECTOR_DIR) ||
                AssetInstaller.fileExists(VECTOR_DEX2OAT_32) ||
                AssetInstaller.fileExists(VECTOR_DEX2OAT_64)
    }

    // Camera 50MP constants
    private const val CAM_DIR = "$HOTFIXES_DIR/camera_50mp"
    private const val CAM_KO_STOCK = "/vendor_dlkm/lib/modules/imgsensor_isp6s.ko"
    private const val CAM_SHIM = "$CAM_DIR/libremosaic_wrapper.so"
    private const val CAM_EDITS = "$CAM_DIR/edits.txt"

    /**
     * Optional raise of the ISO limit of the remosaic plugin, from 3200 to 6400. The three limit constants are
     * `mov wN, #imm` instructions in libmtkcam_3rdparty.mtk.so (bytes 1-2 of each instruction hold the immediate:
     * 3200 = `9081`, 6400 = `2083`). Above the limit a capture falls back to the normal 12.5 MP path; in a dim room the
     * camera reports about ISO 3900, so the default 3200 rarely allows 50 MP indoors at night. Noisier, hence optional.
     */
    private const val PREF_CAM_HIGH_ISO = "CAMERA_50MP_ISO_6400"
    private val ISO_LIMIT_SITES = listOf(267613, 267925, 267993)
    /**
     * The patched driver, built for each kernel line. clang12: LineageOS 23.2 and ZinwaOS. clang22: LineageOS 24 since
     * its kernel moved to clang 22 (December 2026). Sources: bellhopsw/q25-50mp.
     */
    private val CAM_KO_ASSETS = listOf(
        "hotfixes/camera_50mp/imgsensor_isp6s.clang12.ko",
        "hotfixes/camera_50mp/imgsensor_isp6s.clang22.ko",
    )
    /** The patched driver as it is loaded: the fitting one with the vermagic of the installed kernel (see [KoRetarget]). */
    private const val CAM_KO_RUN = "$CAM_DIR/imgsensor_isp6s_run.ko"

    /**
     * Shell snippet that swaps the sensor driver. It only runs when [prepareCameraKo] produced a module this kernel
     * accepts, so a kernel that would refuse it never loses its driver; if the load still fails, the stock one goes back.
     */
    private val CAM_KO_SWAP = """
        if [ -f '$CAM_KO_RUN' ]; then
            rmmod imgsensor_isp6s 2>/dev/null
            insmod '$CAM_KO_RUN' 2>/dev/null || insmod '$CAM_KO_STOCK' 2>/dev/null
        fi
    """.trimIndent()

    private fun getPrefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isHotfixEnabled(context: Context, id: HotfixId): Boolean {
        return getPrefs(context).getBoolean(id.name, false)
    }

    fun setHotfixEnabled(context: Context, id: HotfixId, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(id.name, enabled).apply()
    }

    // -------------------------------------------------------------------------
    // Fixes that replace system files (see FixModule)
    // -------------------------------------------------------------------------

    private const val STOCK_DIR = "$HOTFIXES_DIR/stock"

    /** Fixes whose files travel in the module. */
    private val MODULE_FIXES = listOf(HotfixId.BT_AUDIO, HotfixId.CAMERA_50MP, HotfixId.CAMERA_NR_ISO400, HotfixId.PROXIMITY_FIX, HotfixId.POWER_PROFILE)

    /**
     * Path of an untouched copy of [target] from the running ROM build, or null. While the module is mounted the live
     * file is the patched one, so the first copy taken on each ROM build is kept and used from then on.
     */
    internal fun stockCopy(target: String): String? {
        val dir = "$STOCK_DIR/${FixModule.romBuild()}"
        val copy = "$dir$target"
        if (AssetInstaller.fileExists(copy)) return copy
        if (target in FixModule.state().live) return null
        freshCopies += copy
        val ok = RootShell.run(
            // Copies of earlier builds are of no use any more.
            "for d in '$STOCK_DIR'/*; do [ \"\$d\" = '$dir' ] || rm -rf \"\$d\"; done; " +
                "mkdir -p '${copy.substringBeforeLast('/')}' && cp '$target' '$copy.tmp' && mv '$copy.tmp' '$copy'"
        ).success
        return copy.takeIf { ok }
    }

    /** Copies taken during the current build; dropped if it fails, so a file that was not stock is not kept as such. */
    private val freshCopies = mutableListOf<String>()

    /** Follows symlinks: ZinwaOS keeps the real camera libraries in /vendor/lib64/mt6789. */
    private fun realPath(path: String): String =
        RootShell.run("readlink -f '$path' 2>/dev/null").outString.trim().ifEmpty { path }

    /** Builds the files of one fix; null when they cannot be built for this ROM. */
    private fun buildFiles(context: Context, id: HotfixId): List<FixFile>? = when (id) {
        HotfixId.BT_AUDIO -> buildBtAudio()
        HotfixId.CAMERA_50MP -> buildCamera50mp(context)
        HotfixId.CAMERA_NR_ISO400 -> buildCameraTuning(context)
        HotfixId.PROXIMITY_FIX -> ProximityFixController.buildFiles(context)
        HotfixId.POWER_PROFILE -> PowerProfileFix.buildFiles(context)
        else -> emptyList()
    }

    /**
     * Rebuilds the module from the enabled fixes. A fix that cannot be built is left out, and the result is false if
     * it is [changed] (the one the user just switched) or if the install fails. Blocking (root).
     */
    @Synchronized
    private fun syncModule(context: Context, changed: HotfixId? = null): Boolean {
        val rom = RomProfile.get(context).rom
        var ok = true
        val files = MODULE_FIXES.filter { isHotfixEnabled(context, it) && supportedOn(it, rom) }.flatMap { id ->
            freshCopies.clear()
            buildFiles(context, id) ?: emptyList<FixFile>().also {
                freshCopies.forEach { RootShell.run("rm -f '$it'") }
                Log.w("HotfixController", "$id: files could not be built for this ROM")
                if (id == changed || changed == null) ok = false
            }
        }
        if (files.isNotEmpty() && FixModule.mounter().name == null) return false
        return FixModule.install(context, files) && ok
    }

    private fun supportedOn(id: HotfixId, rom: Rom) = when (id) {
        HotfixId.BT_AUDIO -> rom == Rom.LINEAGE
        HotfixId.CAMERA_50MP, HotfixId.CAMERA_NR_ISO400 -> camera50mpSupported(rom)
        else -> true
    }

    /**
     * Once per app start: after a ROM update the module skips itself, and is rebuilt here from the new ROM's files.
     * Versions up to 4.8 mounted the files directly; that is undone first, or the patched files would pass for stock.
     */
    fun refreshModule(context: Context) {
        val prefs = getPrefs(context)
        val anyEnabled = MODULE_FIXES.any { isHotfixEnabled(context, it) }
        if (!prefs.getBoolean("legacy_mounts_removed", false)) {
            if (anyEnabled) removeLegacyMounts()
            prefs.edit().putBoolean("legacy_mounts_removed", true).remove("JL10_MOUNT_HIDE").apply()
        }
        // Building takes a few seconds of root work: only when the ROM or the app (which brings the patches) changed.
        val key = "${FixModule.romBuild()}|${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}"
        if (prefs.getString("module_built_for", null) == key) return
        if (syncModule(context)) prefs.edit().putString("module_built_for", key).apply()
    }

    private fun removeLegacyMounts() {
        val libs = listOf(CAM_LIBS, listOf("libremosaic_wrapper.so", NR_LIB_NAME)).flatten()
        val targets = libs.flatMap { listOf("/vendor/lib64/$it", "/vendor/lib64/mt6789/$it") } +
            listOf(BT_AUDIO_TARGET, "/system/bin/cameraserver") + ProximityFixController.LEGACY_TARGETS
        RootShell.run(
            """
            OLD=/data/adb/modules/hybrid_mount/hybrid-mount
            for f in ${targets.joinToString(" ")}; do
                [ -x ${'$'}OLD ] && ${'$'}OLD vfs rule del ${'$'}f >/dev/null 2>&1
                i=0; while [ ${'$'}i -lt 8 ] && grep -q " ${'$'}f " /proc/mounts && umount -l ${'$'}f 2>/dev/null; do i=${'$'}((i+1)); done
            done
            umount -l /dev/q25_prox_hw 2>/dev/null
            rm -rf '$CAM_DIR/lib' '$BT_AUDIO_PATCHED' '$NR_DIR/lib' '$HOTFIXES_DIR/jl10_hide.sh' '$HOTFIXES_DIR/jl10_mounts' '$HOTFIXES_DIR/jl10_rules'
            """.trimIndent()
        )
    }

    /** Status of a fix whose key file is one of [targets], once it is known to apply to this phone and ROM. */
    private fun moduleItem(
        context: Context, id: HotfixId, titleRes: Int, descRes: Int, state: FixModule.State, targets: List<String>,
        activeDetail: String? = null,
    ): HotfixItem {
        val enabled = isHotfixEnabled(context, id)
        val live = targets.any { it in state.live }
        val inModule = targets.any { it in state.wanted }
        val detail = when {
            enabled && live -> activeDetail ?: context.getString(R.string.hotfix_status_active_live)
            enabled && state.pendingReboot && inModule -> context.getString(R.string.mount_pending_on)
            !enabled && live -> context.getString(R.string.mount_pending_off)
            enabled && !inModule -> context.getString(R.string.mount_not_built)
            enabled -> context.getString(R.string.mount_not_mounted)
            state.mounter.name == null -> context.getString(R.string.mount_none)
            else -> null
        }
        val status = when {
            live -> HotfixStatus.ACTIVE
            !enabled && state.mounter.name == null -> HotfixStatus.PREREQUISITE_MISSING
            else -> HotfixStatus.AVAILABLE
        }
        return HotfixItem(id, titleRes, descRes, requiresReboot = true, status, detail, isEnabled = enabled, isLiveApplied = live)
    }

    // -------------------------------------------------------------------------
    // Bluetooth Audio
    // -------------------------------------------------------------------------

    fun checkBtAudio(context: Context, state: FixModule.State): HotfixItem {
        val rom = RomProfile.get(context).rom
        val enabled = isHotfixEnabled(context, HotfixId.BT_AUDIO)
        val isLive = BT_AUDIO_TARGET in state.live

        // 1. ROM check: only applicable on LineageOS
        if (rom != Rom.LINEAGE) {
            return HotfixItem(
                id = HotfixId.BT_AUDIO,
                titleRes = R.string.hotfix_bt_audio_title,
                descRes = R.string.hotfix_bt_audio_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_bt_audio_not_needed),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 2. MTK Audio HAL blob check
        if (!AssetInstaller.fileExists(MTK_AUDIO_HAL)) {
            return HotfixItem(
                id = HotfixId.BT_AUDIO,
                titleRes = R.string.hotfix_bt_audio_title,
                descRes = R.string.hotfix_bt_audio_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_bt_audio_not_needed),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 3. Bluetooth target file check
        if (!AssetInstaller.fileExists(BT_AUDIO_TARGET)) {
            return HotfixItem(
                id = HotfixId.BT_AUDIO,
                titleRes = R.string.hotfix_bt_audio_title,
                descRes = R.string.hotfix_bt_audio_desc,
                requiresReboot = false,
                status = HotfixStatus.INCOMPATIBLE,
                statusDetail = context.getString(R.string.hotfix_file_missing, BT_AUDIO_TARGET),
                isEnabled = enabled,
                isLiveApplied = isLive
            )
        }

        // 4. ABI Mismatch check: MTK uses legacy 68-byte struct while BT stack uses 84-byte struct
        val hasMismatch = RootShell.run(
            "grep -q 'playback_track_metadata' '$MTK_AUDIO_HAL' && grep -q 'source_metadata_v7' '$BT_AUDIO_TARGET' && echo yes || echo no"
        ).outString.trim() == "yes"

        if (!hasMismatch && !isLive) {
            return HotfixItem(
                id = HotfixId.BT_AUDIO,
                titleRes = R.string.hotfix_bt_audio_title,
                descRes = R.string.hotfix_bt_audio_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_bt_audio_no_mismatch),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        return moduleItem(context, HotfixId.BT_AUDIO, R.string.hotfix_bt_audio_title, R.string.hotfix_bt_audio_desc, state, listOf(BT_AUDIO_TARGET))
    }

    /** The four bytes checked first are the start of the function being replaced (Thumb `push {r4-r11, lr}`). */
    private fun buildBtAudio(): List<FixFile>? {
        val stock = stockCopy(BT_AUDIO_TARGET) ?: return null
        val ok = RootShell.run(
            """
            [ "${'$'}(dd if='$stock' bs=1 skip=$((0xf534)) count=4 2>/dev/null | xxd -p | tr -d ' \n')" = 2de9f04f ] &&
            cp '$stock' '$BT_AUDIO_PATCHED' &&
            printf '\x01\x20\x70\x47' | dd of='$BT_AUDIO_PATCHED' bs=1 seek=$((0xf534)) conv=notrunc 2>/dev/null
            """.trimIndent()
        ).success
        return if (ok) listOf(FixFile(BT_AUDIO_TARGET, BT_AUDIO_PATCHED)) else null
    }

    // -------------------------------------------------------------------------
    // KeyMint / TEE Software Import (TrickyStore)
    // -------------------------------------------------------------------------

    fun checkKeymintTee(context: Context): HotfixItem {
        val teePath = getAlwaysStrongTeePath()
        val moduleDir = File(teePath).parent ?: "/data/adb/modules/tricky_store"

        // 1. Module check
        if (!AssetInstaller.fileExists(teePath)) {
            return HotfixItem(
                id = HotfixId.KEYMINT_TEE,
                titleRes = R.string.hotfix_keymint_title,
                descRes = R.string.hotfix_keymint_desc,
                requiresReboot = false,
                status = HotfixStatus.PREREQUISITE_MISSING,
                statusDetail = context.getString(R.string.hotfix_keymint_missing_tricky),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 2. Module disabled check (in KernelSU / Magisk / APatch)
        val isModuleDisabled = RootShell.run("[ -f '$moduleDir/disable' ] && echo yes || echo no").outString.trim() == "yes"
        if (isModuleDisabled) {
            return HotfixItem(
                id = HotfixId.KEYMINT_TEE,
                titleRes = R.string.hotfix_keymint_title,
                descRes = R.string.hotfix_keymint_desc,
                requiresReboot = false,
                status = HotfixStatus.PREREQUISITE_MISSING,
                statusDetail = context.getString(R.string.hotfix_keymint_module_disabled),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 3. Hardware HAL check: is KeyMint provided by TrustKernel?
        val isTrustKernel = RootShell.run(
            "[ -x '$TRUSTKERNEL_KEYMINT_BIN' ] || pgrep -f keymint-service.trustkernel >/dev/null 2>&1 && echo yes || echo no"
        ).outString.trim() == "yes"

        if (!isTrustKernel) {
            return HotfixItem(
                id = HotfixId.KEYMINT_TEE,
                titleRes = R.string.hotfix_keymint_title,
                descRes = R.string.hotfix_keymint_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_keymint_not_trustkernel),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 4. Version / MD5 check & live probe
        val curMd5 = RootShell.run("md5sum '$teePath' 2>/dev/null | cut -d' ' -f1").outString.trim()
        val build = teeBuildFor(curMd5)
        val isPatched = build != null && curMd5 == build.patchedMd5
        val isDaemonRunning = RootShell.run("pgrep -f TEESimulator >/dev/null && echo yes || echo no").outString.trim() == "yes"

        val status: HotfixStatus
        val detail: String?

        if (isPatched) {
            status = HotfixStatus.ACTIVE
            detail = if (isDaemonRunning) {
                context.getString(R.string.hotfix_status_active_live)
            } else {
                context.getString(R.string.hotfix_keymint_daemon_stopped)
            }
        } else if (build != null) {
            val hasBugs = probeKeyMintHasBugs()
            if (!hasBugs) {
                status = HotfixStatus.NOT_APPLICABLE
                detail = context.getString(R.string.hotfix_keymint_not_needed)
            } else {
                status = HotfixStatus.AVAILABLE
                detail = if (curMd5 in build.oldPatchedMd5s) {
                    context.getString(R.string.hotfix_keymint_outdated_patch)
                } else {
                    null
                }
            }
        } else {
            status = HotfixStatus.INCOMPATIBLE
            detail = context.getString(R.string.hotfix_keymint_unknown_version, curMd5, SUPPORTED_ALWAYS_STRONG_VERSIONS)
        }

        return HotfixItem(
            id = HotfixId.KEYMINT_TEE,
            titleRes = R.string.hotfix_keymint_title,
            descRes = R.string.hotfix_keymint_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = isPatched,
            isLiveApplied = isPatched && isDaemonRunning
        )
    }

    private fun teeInstallCmd(source: String, teePath: String, moduleDir: String) = """
        cp '$source' '$teePath.tmp' &&
        chmod 644 '$teePath.tmp' &&
        { ctx=${'$'}(ls -Zd '$moduleDir/module.prop' 2>/dev/null | awk '{print ${'$'}1}'); [ -n "${'$'}ctx" ] && chcon "${'$'}ctx" '$teePath.tmp' 2>/dev/null || true; } &&
        mv -f '$teePath.tmp' '$teePath' &&
        killall TEESimulator 2>/dev/null
    """.trimIndent()

    fun applyKeymintTee(context: Context): Boolean {
        val teePath = getAlwaysStrongTeePath()
        if (!AssetInstaller.fileExists(teePath)) return false
        val moduleDir = File(teePath).parent ?: "/data/adb/modules/tricky_store"

        // A patched dex is a full replacement built on one TEESimulator-RS version: on any other build it would pair
        // new native code with old Java and break the daemon. Only the builds in TEE_BUILDS are written to.
        val installedMd5 = RootShell.run("md5sum '$teePath' 2>/dev/null | cut -d' ' -f1").outString.trim()
        val build = teeBuildFor(installedMd5) ?: return false

        // If module was marked disabled, unmark it so it can function
        RootShell.run("rm -f '$moduleDir/disable'")
        installTeePatchedFiles(context)
        if (!AssetInstaller.fileExists(build.patchedPath)) return false
        // Keep a copy of the stock dex of this build: revert restores from it, not from whatever is installed then.
        AssetInstaller.installAsset(context, build.stockAsset, build.stockPath, "644")

        return RootShell.run(teeInstallCmd(build.patchedPath, teePath, moduleDir)).success
    }

    fun revertKeymintTee(context: Context): Boolean {
        val teePath = getAlwaysStrongTeePath()
        if (!AssetInstaller.fileExists(teePath)) return true
        val moduleDir = File(teePath).parent ?: "/data/adb/modules/tricky_store"

        val installedMd5 = RootShell.run("md5sum '$teePath' 2>/dev/null | cut -d' ' -f1").outString.trim()
        val build = teeBuildFor(installedMd5)
        // Not one of our builds (the module was updated to something else, or it is already stock): nothing of ours to undo.
        if (build == null || installedMd5 in build.stockMd5s) return true

        RootShell.run("mkdir -p '$HOTFIXES_DIR'")
        AssetInstaller.installAsset(context, build.stockAsset, build.stockPath, "644")
        if (!AssetInstaller.fileExists(build.stockPath)) return false
        return RootShell.run(teeInstallCmd(build.stockPath, teePath, moduleDir)).success
    }

    // -------------------------------------------------------------------------
    // Vector dex2oat mounts: unmounted for apps by KernelSU (see dex2oat_hide.sh)
    // -------------------------------------------------------------------------

    /** What app processes really see. [names]: some of those that still have a dex2oat mount in their table. */
    internal data class Dex2oatExposure(val mounts: Int, val seeing: Int, val isolated: Int, val checked: Int, val names: String)

    internal fun parseDex2oatStatus(line: String): Dex2oatExposure? {
        val f = line.trim().split(' ')
        val n = f.take(4).mapNotNull { it.toIntOrNull() }
        return if (n.size == 4) Dex2oatExposure(n[0], n[1], n[2], n[3], f.getOrElse(4) { "" }.replace(",", ", ")) else null
    }

    private fun dex2oatExposure(): Dex2oatExposure =
        parseDex2oatStatus(RootShell.run("sh '$VECTOR_SCRIPT' status").outString) ?: Dex2oatExposure(0, 0, 0, 0, "")

    private const val PREF_DEX2OAT_STRICT = "VECTOR_DEX2OAT_STRICT"

    /** Also hide from isolated native services, at the price explained in dex2oat_hide.sh. */
    fun isDex2oatStrict(context: Context): Boolean = getPrefs(context).getBoolean(PREF_DEX2OAT_STRICT, false)

    fun setDex2oatStrict(context: Context, strict: Boolean): Boolean {
        getPrefs(context).edit().putBoolean(PREF_DEX2OAT_STRICT, strict).apply()
        if (!isHotfixEnabled(context, HotfixId.VECTOR_DEX2OAT)) return true
        val ok = installVectorScript(context) && RootShell.run("sh '$VECTOR_SCRIPT' ${if (strict) "strict" else "unstrict"}").success
        reconcileBootScript(context)
        return ok
    }

    private fun installVectorScript(context: Context): Boolean {
        RootShell.run("mkdir -p '$HOTFIXES_DIR'")
        return AssetInstaller.installAsset(context, "hotfixes/dex2oat_hide.sh", VECTOR_SCRIPT, "755").success
    }

    fun checkVectorDex2oat(context: Context): HotfixItem {
        val enabled = isHotfixEnabled(context, HotfixId.VECTOR_DEX2OAT)
        installVectorScript(context)
        val seen = dex2oatExposure()

        fun item(status: HotfixStatus, detail: String, live: Boolean = false) = HotfixItem(
            id = HotfixId.VECTOR_DEX2OAT,
            titleRes = R.string.hotfix_vector_title,
            descRes = R.string.hotfix_vector_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = enabled,
            isLiveApplied = live
        )
        return when {
            !isVectorInstalled() && seen.mounts == 0 ->
                item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_vector_not_installed))
            !AssetInstaller.fileExists(KSUD) ->
                item(HotfixStatus.PREREQUISITE_MISSING, context.getString(R.string.hotfix_vector_missing_ksu))
            seen.mounts == 0 && !enabled ->
                item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_vector_not_needed))
            enabled -> {
                val works = seen.seeing * 2 < seen.checked || seen.checked == 0
                val detail = if (seen.seeing == 0) context.getString(R.string.hotfix_vector_hidden)
                    else context.getString(R.string.hotfix_vector_partial, seen.checked - seen.seeing, seen.checked, seen.names)
                item(if (works) HotfixStatus.ACTIVE else HotfixStatus.AVAILABLE, detail, live = works)
            }
            else -> item(HotfixStatus.AVAILABLE, context.getString(R.string.hotfix_vector_mount_exposed))
        }
    }

    fun applyVectorDex2oat(context: Context): Boolean =
        installVectorScript(context) && RootShell.run("sh '$VECTOR_SCRIPT' apply").success &&
            (!isDex2oatStrict(context) || RootShell.run("sh '$VECTOR_SCRIPT' strict").success)

    fun revertVectorDex2oat(): Boolean = RootShell.run("sh '$VECTOR_SCRIPT' revert").success

    // -------------------------------------------------------------------------
    // Camera 50 MP (S5KJN1)
    // -------------------------------------------------------------------------

    /** LineageOS and ZinwaOS (the same camera HAL bytes; the driver is retargeted to the running kernel). */
    internal fun camera50mpSupported(rom: Rom) = rom == Rom.LINEAGE || rom == Rom.ZINWAOS

    /**
     * Writes [CAM_KO_RUN]: the patched driver that fits this kernel, with the installed driver's vermagic, if (and only if) every
     * imported symbol has the same CRC there. Otherwise removes it, so no driver swap happens. Blocking (root).
     */
    fun prepareCameraKo(context: Context): Boolean {
        val tmp = File(context.cacheDir, "cam_stock.ko")
        val out = File(context.cacheDir, "cam_run.ko")
        try {
            RootShell.run("mkdir -p '$CAM_DIR'; cp '$CAM_KO_STOCK' '${tmp.absolutePath}' && chmod 644 '${tmp.absolutePath}'")
            val stock = tmp.takeIf { it.length() > 0 }?.readBytes()
            // The driver installed in this ROM decides which of ours fits, not the name of the ROM.
            val run = stock?.let { s ->
                CAM_KO_ASSETS.firstNotNullOfOrNull { a ->
                    KoRetarget.retarget(context.assets.open(a).use { it.readBytes() }, s)
                }
            }
            if (run == null) {
                RootShell.run("rm -f '$CAM_KO_RUN'")
                return false
            }
            out.writeBytes(run)
            return RootShell.run("cp '${out.absolutePath}' '$CAM_KO_RUN' && chmod 644 '$CAM_KO_RUN'").success
        } finally {
            tmp.delete(); out.delete()
        }
    }

    fun isCameraHighIso(context: Context): Boolean = getPrefs(context).getBoolean(PREF_CAM_HIGH_ISO, false)

    /** Stores the choice and, if the hotfix is on, rebuilds the module with it. Blocking (root). */
    fun setCameraHighIso(context: Context, enabled: Boolean): Boolean {
        getPrefs(context).edit().putBoolean(PREF_CAM_HIGH_ISO, enabled).apply()
        return if (isHotfixEnabled(context, HotfixId.CAMERA_50MP)) applyModuleFix(context, HotfixId.CAMERA_50MP) else true
    }

    fun checkCamera50mp(context: Context, state: FixModule.State): HotfixItem {
        val rom = RomProfile.get(context).rom

        if (!AssetInstaller.fileExists(CAM_KO_STOCK)) {
            return HotfixItem(
                id = HotfixId.CAMERA_50MP,
                titleRes = R.string.hotfix_camera_title,
                descRes = R.string.hotfix_camera_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_camera_sensor_missing),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        if (!camera50mpSupported(rom)) {
            return HotfixItem(
                id = HotfixId.CAMERA_50MP,
                titleRes = R.string.hotfix_camera_title,
                descRes = R.string.hotfix_camera_desc,
                requiresReboot = false,
                status = HotfixStatus.INCOMPATIBLE,
                statusDetail = context.getString(R.string.hotfix_camera_incompatible_rom),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        if (!isHotfixEnabled(context, HotfixId.CAMERA_50MP) && !prepareCameraKo(context)) {
            return HotfixItem(
                id = HotfixId.CAMERA_50MP,
                titleRes = R.string.hotfix_camera_title,
                descRes = R.string.hotfix_camera_desc,
                requiresReboot = true,
                status = HotfixStatus.INCOMPATIBLE,
                statusDetail = context.getString(R.string.hotfix_camera_driver_mismatch)
            )
        }

        return moduleItem(context, HotfixId.CAMERA_50MP, R.string.hotfix_camera_title, R.string.hotfix_camera_desc, state, vendorLibPaths(CAM_KEY_LIB))
    }

    private val CAM_LIBS = listOf("libmtkcam_metastore.so", "libmtkcam_3rdparty.mtk.so", "libmtkcam_featurepolicy.so")
    private const val CAM_KEY_LIB = "libmtkcam_3rdparty.mtk.so"

    /** Where a vendor library can live: directly in lib64 (LineageOS) or in lib64/mt6789 (ZinwaOS). */
    private fun vendorLibPaths(lib: String) = listOf("/vendor/lib64/$lib", "/vendor/lib64/mt6789/$lib")

    /** Shell lines that move the ISO limit of the built 3rdparty library to 6400 (nothing when [high] is false). */
    private fun isoPatchScript(high: Boolean): String {
        if (!high) return ""
        val lib = "$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so"
        return ISO_LIMIT_SITES.joinToString("\n") { off ->
            "[ -f '$lib' ] && [ \"${'$'}(dd if='$lib' bs=1 skip=$off count=2 2>/dev/null | xxd -p | tr -d ' \\n')\" = 9081 ] && " +
                "echo -n 2083 | xxd -r -p | dd of='$lib' bs=1 seek=$off conv=notrunc 2>/dev/null"
        }
    }

    /**
     * Patched copies of the camera libraries. The old bytes at every offset of edits.txt are checked first, so this
     * works on LineageOS and ZinwaOS alike and refuses a build the edits were not made for.
     */
    private fun buildCamera50mp(context: Context): List<FixFile>? {
        RootShell.run("rm -rf '$CAM_DIR/lib'; mkdir -p '$CAM_DIR/lib'")
        AssetInstaller.installAsset(context, "hotfixes/camera_50mp/edits.txt", CAM_EDITS, "644")
        AssetInstaller.installAsset(context, "hotfixes/camera_50mp/libremosaic_wrapper.so", CAM_SHIM, "644")
        // Without the driver the libraries only give an upscaled photo, so there is no point in mounting them.
        if (!prepareCameraKo(context)) return null

        val targets = CAM_LIBS.associateWith { realPath("/vendor/lib64/$it") } + ("cameraserver" to "/system/bin/cameraserver")
        val calls = targets.map { (name, target) -> "build_lib $name '${stockCopy(target) ?: return null}' || exit 1" }
        val built = RootShell.run("(\n" + """
            build_lib() {
                name=${'$'}1; src=${'$'}2; dst='$CAM_DIR/lib/'${'$'}1
                cp "${'$'}src" "${'$'}dst" || return 1
                patched=0; total=0
                while read -r n off old new; do
                    [ "${'$'}n" = "${'$'}name" ] || continue
                    byte_len=${'$'}(( ${'$'}{#old} / 2 ))
                    cur=${'$'}(dd if="${'$'}dst" bs=1 skip="${'$'}off" count="${'$'}byte_len" 2>/dev/null | xxd -p | tr -d ' \n')
                    total=${'$'}((total+1))
                    if [ "${'$'}cur" = "${'$'}old" ]; then
                        echo -n "${'$'}new" | xxd -r -p | dd of="${'$'}dst" bs=1 seek="${'$'}off" conv=notrunc 2>/dev/null
                        patched=${'$'}((patched+1))
                    fi
                done < '$CAM_EDITS'
                # Nothing matched: not the build these edits are for (e.g. the 19 KB cameraserver on ZinwaOS), skip it.
                # Only some matched: a half-patched library must never be used (it can jump into unpatched code).
                if [ "${'$'}patched" -ne "${'$'}total" ]; then
                    rm -f "${'$'}dst"
                    [ "${'$'}patched" -eq 0 ] && return 0
                    return 1
                fi
            }
        """.trimIndent() + "\n" + calls.joinToString("\n") + "\n" + isoPatchScript(isCameraHighIso(context)) + "\ntrue\n)").success
        // cameraserver only needs the patch where it holds the capture code (LineageOS); the three libraries always do.
        if (!built || CAM_LIBS.any { !AssetInstaller.fileExists("$CAM_DIR/lib/$it") }) return null

        val files = CAM_LIBS.map { FixFile(targets.getValue(it), "$CAM_DIR/lib/$it") }.toMutableList()
        // The shim is a new file: next to the libraries that load it.
        files += files.map { it.target.substringBeforeLast('/') }.plus("/vendor/lib64").distinct()
            .map { FixFile("$it/libremosaic_wrapper.so", CAM_SHIM) }
        if (AssetInstaller.fileExists("$CAM_DIR/lib/cameraserver")) {
            files += FixFile("/system/bin/cameraserver", "$CAM_DIR/lib/cameraserver", "u:object_r:cameraserver_exec:s0", "0755")
        }
        return files
    }

    // -------------------------------------------------------------------------
    // Camera Samsung A15 ISP tuning port (S5KJN1, selectable Pure / Vivid)
    // -------------------------------------------------------------------------

    private const val NR_DIR = "$HOTFIXES_DIR/camera_a15_tuning"
    private const val NR_LIB_NAME = "s5kjn1_mipi_raw_tuning.so"
    private const val NR_LIB_PATCHED = "$NR_DIR/lib/$NR_LIB_NAME"
    private const val NR_STOCK_SHA256 = "e7ba388e8da485ffdb40b5e33a12d0fcefbd043e1a2ad9276c751fe4186f2265"
    private const val KEY_CAMERA_TUNING_PROFILE = "camera_tuning_profile"

    private fun tuningLib(): String? = "/vendor/lib64/$NR_LIB_NAME".takeIf { AssetInstaller.fileExists(it) }?.let(::realPath)

    fun getCameraTuningProfile(context: Context): CameraTuningProfile =
        CameraTuningProfile.fromKey(getPrefs(context).getString(KEY_CAMERA_TUNING_PROFILE, null))

    fun setCameraTuningProfile(context: Context, profile: CameraTuningProfile): Boolean {
        getPrefs(context).edit().putString(KEY_CAMERA_TUNING_PROFILE, profile.key).apply()
        return if (isHotfixEnabled(context, HotfixId.CAMERA_NR_ISO400)) applyModuleFix(context, HotfixId.CAMERA_NR_ISO400) else true
    }

    /** Whether [file] is the exact stock library these delta patches were built from. */
    private fun isStockTuning(file: String): Boolean =
        RootShell.run("sha256sum '$file' 2>/dev/null | cut -d' ' -f1").outString.trim().lowercase() == NR_STOCK_SHA256

    fun checkCameraNrIso400(context: Context, state: FixModule.State): HotfixItem {
        val profile = getCameraTuningProfile(context)
        val profileLabelRes = when (profile) {
            CameraTuningProfile.A15_PURE -> R.string.hotfix_camnr_profile_pure
            CameraTuningProfile.A15_VIVID -> R.string.hotfix_camnr_profile_vivid
        }
        fun item(status: HotfixStatus, detail: String) = HotfixItem(
            id = HotfixId.CAMERA_NR_ISO400,
            titleRes = R.string.hotfix_camnr_title,
            descRes = R.string.hotfix_camnr_desc,
            requiresReboot = true,
            status = status,
            statusDetail = detail,
        )
        val target = tuningLib()
            ?: return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_camera_sensor_missing))
        if (!camera50mpSupported(RomProfile.get(context).rom)) {
            return item(HotfixStatus.INCOMPATIBLE, context.getString(R.string.hotfix_camera_incompatible_rom))
        }
        if (target !in state.live && !isStockTuning(target)) {
            return item(HotfixStatus.INCOMPATIBLE, context.getString(R.string.hotfix_camnr_unknown_build))
        }
        return moduleItem(
            context, HotfixId.CAMERA_NR_ISO400, R.string.hotfix_camnr_title, R.string.hotfix_camnr_desc, state, listOf(target),
            activeDetail = context.getString(R.string.hotfix_camnr_active_profile, context.getString(profileLabelRes))
        )
    }

    private fun buildCameraTuning(context: Context): List<FixFile>? {
        val target = tuningLib() ?: return null
        val stock = stockCopy(target)?.takeIf(::isStockTuning) ?: return null
        val profile = getCameraTuningProfile(context)
        val tmpIn = File(context.cacheDir, "jn1_stock.so")
        val tmpOut = File(context.cacheDir, "jn1_patched.so")
        try {
            if (!RootShell.run("cp '$stock' '${tmpIn.absolutePath}' && chmod 644 '${tmpIn.absolutePath}'").success) return null
            val patched = context.assets.open(profile.assetPath).use { BinaryPatcher.applyGzipPatch(tmpIn.readBytes(), it) }
            tmpOut.writeBytes(patched)
            RootShell.run("mkdir -p '$NR_DIR/lib' && cp '${tmpOut.absolutePath}' '$NR_LIB_PATCHED'")
            val written = RootShell.run("sha256sum '$NR_LIB_PATCHED' 2>/dev/null | cut -d' ' -f1").outString.trim().lowercase()
            return if (written == BinaryPatcher.sha256Hex(patched)) listOf(FixFile(target, NR_LIB_PATCHED)) else null
        } catch (e: Exception) {
            Log.e("HotfixController", "Failed to build ${profile.key} camera tuning", e)
            return null
        } finally {
            tmpIn.delete()
            tmpOut.delete()
        }
    }

    // -------------------------------------------------------------------------
    // Touchscreen Corner Calibration (native Android TouchAffineTransformation)
    // -------------------------------------------------------------------------

    fun checkTouchCalibration(context: Context): HotfixItem {
        fun item(status: HotfixStatus, detail: String? = null, live: Boolean = false) = HotfixItem(
            id = HotfixId.TOUCH_CALIBRATION,
            titleRes = R.string.hotfix_touch_cal_title,
            descRes = R.string.hotfix_touch_cal_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = isHotfixEnabled(context, HotfixId.TOUCH_CALIBRATION) || live,
            isLiveApplied = live
        )

        val info = TouchCalibrationController.inspect()
            ?: return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_touch_cal_missing))

        val live = !info.liveAffine.isIdentity()
        if (live) {
            val customMatrix = TouchCalibrationController.getCustomMatrix(context)
            val label = when {
                customMatrix != null && info.liveAffine.approxEquals(customMatrix) -> {
                    val rms = TouchCalibrationController.getCustomRmsPx(context)
                    if (rms != null) context.getString(R.string.hotfix_touch_cal_profile_custom_rms, rms)
                    else context.getString(R.string.hotfix_touch_cal_profile_custom)
                }
                info.liveAffine.approxEquals(AffineCalibration.Q25_PRESET) ->
                    context.getString(R.string.hotfix_touch_cal_profile_preset)
                else -> context.getString(R.string.hotfix_touch_cal_profile_custom)
            }
            return item(
                HotfixStatus.ACTIVE,
                context.getString(R.string.hotfix_touch_cal_active_profile, label),
                live = true
            )
        }
        return item(HotfixStatus.AVAILABLE)
    }

    fun applyTouchCalibration(context: Context): Boolean =
        TouchCalibrationController.applyMatrix(TouchCalibrationController.getTargetMatrix(context))

    fun revertTouchCalibration(): Boolean =
        TouchCalibrationController.resetToIdentity()

    // -------------------------------------------------------------------------
    // Proximity Sensor Fix (HX32062SE adaptive raw-ADC proxy HAL)
    // -------------------------------------------------------------------------

    fun checkProximityFix(context: Context, state: FixModule.State): HotfixItem {
        val prox = ProximityFixController.inspect()
        fun item(status: HotfixStatus, detail: String, live: Boolean = false) = HotfixItem(
            id = HotfixId.PROXIMITY_FIX,
            titleRes = R.string.hotfix_prox_fix_title,
            descRes = R.string.hotfix_prox_fix_desc,
            requiresReboot = true,
            status = status,
            statusDetail = detail,
            isEnabled = live,
            isLiveApplied = live
        )
        if (!prox.supported) return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.prox_unavailable))
        // The separate KernelSU module does the same job; two proxies must not be stacked.
        if (prox.standaloneModuleInstalled) {
            return item(HotfixStatus.ACTIVE, context.getString(R.string.hotfix_prox_fix_ksu_active), live = true).copy(locked = true)
        }
        return moduleItem(
            context, HotfixId.PROXIMITY_FIX, R.string.hotfix_prox_fix_title, R.string.hotfix_prox_fix_desc, state,
            listOf(ProximityFixController.VENDOR_HAL_PATH)
        )
    }

    // -------------------------------------------------------------------------
    // Battery use per app (power profile)
    // -------------------------------------------------------------------------

    fun checkPowerProfile(context: Context, state: FixModule.State): HotfixItem {
        val item = moduleItem(
            context, HotfixId.POWER_PROFILE, R.string.hotfix_power_profile_title, R.string.hotfix_power_profile_desc, state,
            listOf(PowerProfileFix.TARGET)
        )
        // Offered only where the ROM's profile is a placeholder; a real one must not be replaced with estimates.
        if (item.isEnabled || item.isLiveApplied || PowerProfileFix.romProfileIsPlaceholder()) return item
        return item.copy(status = HotfixStatus.NOT_APPLICABLE, statusDetail = context.getString(R.string.hotfix_power_profile_not_needed))
    }

    // -------------------------------------------------------------------------
    // Universal Controller API
    // -------------------------------------------------------------------------

    fun getAllHotfixes(context: Context, state: FixModule.State = FixModule.state()): List<HotfixItem> {
        return listOf(
            checkTouchCalibration(context),
            checkProximityFix(context, state),
            checkBtAudio(context, state),
            checkCamera50mp(context, state),
            checkKeymintTee(context),
            checkVectorDex2oat(context),
            checkCameraNrIso400(context, state),
            checkPowerProfile(context, state)
        )
    }

    /** Rebuilds the module after [id] was switched or one of its options changed. */
    private fun applyModuleFix(context: Context, id: HotfixId): Boolean {
        val ok = syncModule(context, id)
        reconcileBootScript(context)
        return ok
    }

    fun toggleHotfix(context: Context, id: HotfixId, enable: Boolean): Boolean {
        if (enable && !supportedOn(id, RomProfile.get(context).rom)) {
            setHotfixEnabled(context, id, false)
            return false
        }
        setHotfixEnabled(context, id, enable)
        if (id in MODULE_FIXES) {
            val ok = applyModuleFix(context, id)
            if (!ok && enable) {
                setHotfixEnabled(context, id, false)
                reconcileBootScript(context)
            }
            return ok
        }
        val success = when (id) {
            HotfixId.KEYMINT_TEE -> if (enable) applyKeymintTee(context) else revertKeymintTee(context)
            HotfixId.VECTOR_DEX2OAT -> if (enable) applyVectorDex2oat(context) else revertVectorDex2oat()
            else -> if (enable) applyTouchCalibration(context) else revertTouchCalibration()
        }
        reconcileBootScript(context)
        return success
    }

    /**
     * Reconciles the boot script in /data/adb/service.d: the boot work that is not a mounted file (those are in
     * [FixModule]), such as loading the camera driver that goes with the mounted camera libraries.
     */
    fun reconcileBootScript(context: Context) {
        val oneEuro = TouchCalibrationController.isOneEuroCustomEnabled(context)
        val anyEnabled = oneEuro || HotfixId.entries.any {
            it in listOf(HotfixId.CAMERA_50MP, HotfixId.KEYMINT_TEE, HotfixId.VECTOR_DEX2OAT) && isHotfixEnabled(context, it)
        }
        if (!anyEnabled) {
            RootShell.run("rm -f '$BOOT_SCRIPT'")
            return
        }

        val rom = RomProfile.get(context).rom
        val cam = isHotfixEnabled(context, HotfixId.CAMERA_50MP) && camera50mpSupported(rom)
        val keymint = isHotfixEnabled(context, HotfixId.KEYMINT_TEE)
        val vector = isHotfixEnabled(context, HotfixId.VECTOR_DEX2OAT)

        val script = StringBuilder()
        script.appendLine("#!/system/bin/sh")
        script.appendLine("# Generated by Q25 Toolbox - System Hotfixes Boot Service")
        script.appendLine()

        if (vector) {
            installVectorScript(context)
            script.appendLine("# Vector dex2oat mounts: tell KernelSU to unmount them for apps (waits for Vector to mount them)")
            script.appendLine("[ -f '$VECTOR_SCRIPT' ] && sh '$VECTOR_SCRIPT' boot${if (isDex2oatStrict(context)) " strict" else ""} >/dev/null 2>&1 &")
            script.appendLine()
        }

        if (cam) {
            // The driver only goes with the patched library, so it is swapped only if that one is really mounted.
            script.appendLine("# Camera 50 MP: sensor driver")
            script.appendLine("if cmp -s '$CAM_DIR/lib/$CAM_KEY_LIB' /vendor/lib64/$CAM_KEY_LIB; then")
            script.appendLine("    stop camerahalserver 2>/dev/null")
            script.appendLine("    stop cameraserver 2>/dev/null")
            script.appendLine("    while pidof camerahalserver >/dev/null; do killall -9 camerahalserver 2>/dev/null; sleep 0.2; done")
            script.appendLine("    while pidof cameraserver >/dev/null; do killall -9 cameraserver 2>/dev/null; sleep 0.2; done")
            script.appendLine("    i=0; while [ \"\$(cat /sys/module/imgsensor_isp6s/refcnt 2>/dev/null)\" != 0 ] && [ \$i -lt 20 ]; do sleep 0.2; i=\$((i+1)); done")
            CAM_KO_SWAP.lines().forEach { script.appendLine("    $it") }
            script.appendLine("    for i in \$(seq 1 40); do")
            script.appendLine("        [ -e /dev/seninf ] && [ -e /dev/kd_camera_hw ] && break")
            script.appendLine("        sleep 0.1")
            script.appendLine("    done")
            script.appendLine("    sleep 0.5")
            script.appendLine("    NODES=\"kd_camera_hw seninf seninf_n3d camera-isp camera-mem camera-dip camera-fdvt camera-rsc camera_eeprom0 camera_eeprom1 camera_eeprom2\"")
            script.appendLine("    for d in \$NODES; do chown system:camera /dev/\$d 2>/dev/null; chmod 0660 /dev/\$d 2>/dev/null; done")
            script.appendLine("    { for i in \$(seq 1 10); do sleep 1; for d in kd_camera_hw seninf seninf_n3d; do chown system:camera /dev/\$d 2>/dev/null; chmod 0660 /dev/\$d 2>/dev/null; done; done; } &")
            script.appendLine("    start camerahalserver 2>/dev/null")
            script.appendLine("    sleep 1")
            script.appendLine("    start cameraserver 2>/dev/null")
            script.appendLine("fi")
            script.appendLine()
        }

        if (keymint) {
            val teePath = getAlwaysStrongTeePath()
            installTeePatchedFiles(context)
            script.appendLine("# AlwaysStrong / KeyMint Software Import")
            script.appendLine("if [ -f '$teePath' ]; then")
            script.appendLine("    cur=\$(md5sum '$teePath' 2>/dev/null | cut -d' ' -f1)")
            // One branch per engine build: a patched dex is only written over the build it was made for. After an
            // AlwaysStrong update the installed file is the new build's stock one and gets that build's patch.
            script.appendLine("    case \"\$cur\" in")
            TEE_BUILDS.forEach { b ->
                val sources = (b.stockMd5s + b.oldPatchedMd5s).joinToString("|")
                script.appendLine("        $sources)")
                script.appendLine("            if [ -f '${b.patchedPath}' ]; then")
                script.appendLine("                cp '${b.patchedPath}' '$teePath'")
                script.appendLine("                chmod 644 '$teePath'")
                script.appendLine("                killall TEESimulator 2>/dev/null")
                script.appendLine("            fi")
                script.appendLine("            ;;")
            }
            script.appendLine("    esac")
            script.appendLine("fi")
            script.appendLine()
        }

        if (oneEuro) {
            script.appendLine("# Touchscreen One Euro filter parameters")
            script.appendLine(TouchCalibrationController.buildOneEuroBootSnippet(TouchCalibrationController.getSavedOneEuro(context)))
            script.appendLine()
        }

        val tmpFile = File(context.filesDir, "q25_hotfixes_boot.sh")
        tmpFile.writeText(script.toString())
        RootShell.run("mkdir -p /data/adb/service.d && cp '${tmpFile.absolutePath}' '$BOOT_SCRIPT' && chmod 755 '$BOOT_SCRIPT'")
    }
}
