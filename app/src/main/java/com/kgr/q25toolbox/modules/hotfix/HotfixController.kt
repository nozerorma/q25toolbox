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

    /**
     * Probes whether Vector's dex2oat bind mounts are actively exposed in /proc/mounts
     * or /proc/self/mountinfo (the failure check, like probeKeyMintPkcs8Import).
     */
    fun probeVectorMountExposure(): Boolean {
        val mounts = RootShell.run("grep -E ' /apex/com.android.art/bin/dex2oat(32|64) ' /proc/mounts 2>/dev/null").outString.trim()
        return mounts.isNotEmpty()
    }

    fun isVectorInstalled(): Boolean {
        return AssetInstaller.fileExists(VECTOR_DIR) ||
                AssetInstaller.fileExists(VECTOR_DEX2OAT_32) ||
                AssetInstaller.fileExists(VECTOR_DEX2OAT_64)
    }

    // Camera 50MP constants
    private const val CAM_DIR = "$HOTFIXES_DIR/camera_50mp"
    private const val CAM_KO_STOCK = "/vendor_dlkm/lib/modules/imgsensor_isp6s.ko"
    private const val CAM_KO_PATCHED = "$CAM_DIR/imgsensor_isp6s.ko"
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
    /** The patched driver as it is loaded: [CAM_KO_PATCHED] with the vermagic of the installed kernel (see [KoRetarget]). */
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
    // Bluetooth Audio
    // -------------------------------------------------------------------------

    fun checkBtAudio(context: Context): HotfixItem {
        val rom = RomProfile.get(context).rom
        val enabled = isHotfixEnabled(context, HotfixId.BT_AUDIO)
        val isLive = VfsManager.isRedirectActive(BT_AUDIO_TARGET)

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

        return HotfixItem(
            id = HotfixId.BT_AUDIO,
            titleRes = R.string.hotfix_bt_audio_title,
            descRes = R.string.hotfix_bt_audio_desc,
            requiresReboot = false,
            status = if (isLive) HotfixStatus.ACTIVE else HotfixStatus.AVAILABLE,
            statusDetail = if (isLive) context.getString(R.string.hotfix_status_active_live) else null,
            isEnabled = enabled,
            isLiveApplied = isLive
        )
    }

    fun applyBtAudio(): Boolean {
        val prepareCmd = """
            mkdir -p '$HOTFIXES_DIR' &&
            cp '$BT_AUDIO_TARGET' '$BT_AUDIO_PATCHED' &&
            printf '\x01\x20\x70\x47' | dd of='$BT_AUDIO_PATCHED' bs=1 seek=$((0xf534)) conv=notrunc &&
            chmod 755 '$BT_AUDIO_PATCHED' &&
            chcon u:object_r:vendor_file:s0 '$BT_AUDIO_PATCHED'
        """.trimIndent()

        val prepRes = RootShell.run(prepareCmd)
        if (!prepRes.success) return false

        val redirected = VfsManager.addRedirect(BT_AUDIO_TARGET, BT_AUDIO_PATCHED)
        if (redirected) {
            RootShell.run("killall android.hardware.audio.service audioserver 2>/dev/null")
            return true
        }
        return false
    }

    fun revertBtAudio(): Boolean {
        VfsManager.removeRedirect(BT_AUDIO_TARGET)
        RootShell.run("killall android.hardware.audio.service audioserver 2>/dev/null")
        return !VfsManager.isRedirectActive(BT_AUDIO_TARGET)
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
    // Vector dex2oat Bind Mount Hide (Hybrid Mount VFS + KSU kernel_umount)
    // -------------------------------------------------------------------------

    fun checkVectorDex2oat(context: Context): HotfixItem {
        val enabled = isHotfixEnabled(context, HotfixId.VECTOR_DEX2OAT)
        val vectorInstalled = isVectorInstalled()
        val isExposed = probeVectorMountExposure()
        val vfsReady = VfsManager.isVfsReady()
        val hasKsu = AssetInstaller.fileExists(KSUD)

        // 1. Module check: If Vector is not installed and no dex2oat mounts exist, not applicable
        if (!vectorInstalled && !isExposed) {
            return HotfixItem(
                id = HotfixId.VECTOR_DEX2OAT,
                titleRes = R.string.hotfix_vector_title,
                descRes = R.string.hotfix_vector_desc,
                requiresReboot = false,
                status = HotfixStatus.NOT_APPLICABLE,
                statusDetail = context.getString(R.string.hotfix_vector_not_installed),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        // 2. Prerequisite check: either VFS (Hybrid Mount) or KernelSU kernel_umount needed
        if (!vfsReady && !hasKsu) {
            return HotfixItem(
                id = HotfixId.VECTOR_DEX2OAT,
                titleRes = R.string.hotfix_vector_title,
                descRes = R.string.hotfix_vector_desc,
                requiresReboot = false,
                status = HotfixStatus.PREREQUISITE_MISSING,
                statusDetail = context.getString(R.string.hotfix_vector_missing_ksu),
                isEnabled = false,
                isLiveApplied = false
            )
        }

        val isVfsActive = VfsManager.isRedirectActive(DEX2OAT_32) && VfsManager.isRedirectActive(DEX2OAT_64)
        val ksuHidden = if (hasKsu) {
            val listOutput = RootShell.run("'$KSUD' kernel umount list 2>/dev/null").outString
            listOutput.contains(DEX2OAT_32) && listOutput.contains(DEX2OAT_64)
        } else false

        val isLive = (!isExposed && isVfsActive) || (enabled && (isVfsActive || ksuHidden))

        val status: HotfixStatus
        val detail: String?

        if (isLive) {
            status = HotfixStatus.ACTIVE
            detail = if (isVfsActive && !isExposed) {
                context.getString(R.string.hotfix_status_active_live)
            } else {
                context.getString(R.string.hotfix_vector_hidden)
            }
        } else if (isExposed) {
            // Failure detected! Live probe shows dex2oat bind mounts exposed in /proc/mounts
            status = HotfixStatus.AVAILABLE
            detail = context.getString(R.string.hotfix_vector_mount_exposed)
        } else {
            status = HotfixStatus.NOT_APPLICABLE
            detail = context.getString(R.string.hotfix_vector_not_needed)
        }

        return HotfixItem(
            id = HotfixId.VECTOR_DEX2OAT,
            titleRes = R.string.hotfix_vector_title,
            descRes = R.string.hotfix_vector_desc,
            requiresReboot = !vfsReady,
            status = status,
            statusDetail = detail,
            isEnabled = isLive || enabled,
            isLiveApplied = isLive && !isExposed
        )
    }

    fun applyVectorDex2oat(): Boolean {
        var success = false

        // 1. Primary path: Hybrid Mount VFS (redirects kernel path and unmounts bind mount cleanly,
        // leaving 0 mount records in /proc/*/mountinfo in ALL namespaces including Android 17 zygote_next)
        if (VfsManager.isVfsReady() && AssetInstaller.fileExists(VECTOR_DEX2OAT_32)) {
            val r32 = VfsManager.addRedirect(DEX2OAT_32, VECTOR_DEX2OAT_32)
            val r64 = VfsManager.addRedirect(DEX2OAT_64, VECTOR_DEX2OAT_64)
            if (r32 && r64) {
                // Lazily unmount bind mount so it disappears from mountinfo everywhere
                RootShell.run("umount -l '$DEX2OAT_32' 2>/dev/null; umount -l '$DEX2OAT_64' 2>/dev/null")
                success = true
            }
        }

        // 2. Secondary / defense-in-depth: KernelSU kernel_umount
        if (AssetInstaller.fileExists(KSUD)) {
            val cmd = """
                '$KSUD' feature set kernel_umount 1 >/dev/null 2>&1 &&
                '$KSUD' kernel umount add '$DEX2OAT_32' >/dev/null 2>&1 &&
                '$KSUD' kernel umount add '$DEX2OAT_64' >/dev/null 2>&1
            """.trimIndent()
            val ksuRes = RootShell.run(cmd).success
            if (ksuRes) success = true
        }

        return success
    }

    fun revertVectorDex2oat(): Boolean {
        var reverted = false
        if (VfsManager.isVfsReady()) {
            VfsManager.removeRedirect(DEX2OAT_32)
            VfsManager.removeRedirect(DEX2OAT_64)
            reverted = true
        }
        if (AssetInstaller.fileExists(KSUD)) {
            val cmd = """
                '$KSUD' kernel umount del '$DEX2OAT_32' >/dev/null 2>&1 &&
                '$KSUD' kernel umount del '$DEX2OAT_64' >/dev/null 2>&1
            """.trimIndent()
            if (RootShell.run(cmd).success) reverted = true
        }
        return reverted
    }

    // -------------------------------------------------------------------------
    // John Launcher (JL10) Mount Hide (Hybrid Mount VFS)
    // -------------------------------------------------------------------------

    private const val JL10_MODULE = "/data/adb/modules/bb10launcher_quickstep"
    private const val JL10_SCRIPT = "$HOTFIXES_DIR/jl10_hide.sh"

    /**
     * The JL10 QuickStep module bind-mounts copies of /product/overlay, /system/etc/permissions and
     * /system/priv-app (that is how JL10 becomes a privileged app). Their source folders carry the
     * module id, so a mountinfo line naming it is a mount apps can see.
     */
    fun probeJl10MountExposure(): Boolean =
        RootShell.run("grep -q bb10launcher_quickstep /proc/self/mountinfo && echo yes || echo no").outString.trim() == "yes"

    fun isJl10Installed(): Boolean = AssetInstaller.fileExists("$JL10_MODULE/module.prop")

    private fun jl10RulesActive(): Boolean =
        VfsManager.getActiveRules().any { it.realPath.contains("bb10launcher_quickstep") }

    fun checkJl10MountHide(context: Context): HotfixItem {
        val enabled = isHotfixEnabled(context, HotfixId.JL10_MOUNT_HIDE)
        val exposed = probeJl10MountExposure()
        val vfsReady = VfsManager.isVfsReady()

        fun item(status: HotfixStatus, detail: String?, live: Boolean = false) = HotfixItem(
            id = HotfixId.JL10_MOUNT_HIDE,
            titleRes = R.string.hotfix_jl10_title,
            descRes = R.string.hotfix_jl10_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = live || enabled,
            isLiveApplied = live
        )

        if (!isJl10Installed() && !exposed) {
            return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_jl10_not_installed))
        }
        // No kernel_umount fallback here: unmounting the folders for apps only would not cover system_server,
        // and the files have to stay reachable for it. The VFS is the only way.
        if (!vfsReady) {
            return item(HotfixStatus.PREREQUISITE_MISSING, context.getString(R.string.hotfix_jl10_missing_vfs))
        }
        return when {
            !exposed && jl10RulesActive() -> item(HotfixStatus.ACTIVE, context.getString(R.string.hotfix_jl10_hidden), live = true)
            exposed -> item(HotfixStatus.AVAILABLE, context.getString(R.string.hotfix_jl10_mount_exposed))
            else -> item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_jl10_not_needed))
        }
    }

    /** Installs the helper script, then runs [mode] (apply / revert). Blocking. True when the script ended with 0. */
    private fun runJl10Script(context: Context, mode: String): Boolean {
        val installed = AssetInstaller.installAsset(context, "hotfixes/jl10_hide.sh", JL10_SCRIPT, "755")
        if (!installed.success) return false
        return RootShell.run("sh '$JL10_SCRIPT' $mode").success
    }

    fun applyJl10MountHide(context: Context): Boolean = runJl10Script(context, "apply")

    fun revertJl10MountHide(context: Context): Boolean = runJl10Script(context, "revert")

    // -------------------------------------------------------------------------
    // Camera 50 MP (S5KJN1)
    // -------------------------------------------------------------------------

    /** LineageOS and ZinwaOS (the same camera HAL bytes; the driver is retargeted to the running kernel). */
    internal fun camera50mpSupported(rom: Rom) = rom == Rom.LINEAGE || rom == Rom.ZINWAOS

    /**
     * Writes [CAM_KO_RUN]: the bundled patched driver with the installed driver's vermagic, if (and only if) every
     * imported symbol has the same CRC there. Otherwise removes it, so no driver swap happens. Blocking (root).
     */
    fun prepareCameraKo(context: Context): Boolean {
        val tmp = File(context.cacheDir, "cam_stock.ko")
        val out = File(context.cacheDir, "cam_run.ko")
        try {
            RootShell.run("cp '$CAM_KO_STOCK' '${tmp.absolutePath}' && chmod 644 '${tmp.absolutePath}'")
            val stock = tmp.takeIf { it.length() > 0 }?.readBytes()
            val patched = context.assets.open("hotfixes/camera_50mp/imgsensor_isp6s.ko").use { it.readBytes() }
            val run = stock?.let { KoRetarget.retarget(patched, it) }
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

    /** Stores the choice and, if the hotfix is on, rebuilds the libraries with it. Blocking (root). */
    fun setCameraHighIso(context: Context, enabled: Boolean): Boolean {
        getPrefs(context).edit().putBoolean(PREF_CAM_HIGH_ISO, enabled).apply()
        return if (isHotfixEnabled(context, HotfixId.CAMERA_50MP)) applyCamera50mp(context) else true
    }

    fun checkCamera50mp(context: Context): HotfixItem {
        val rom = RomProfile.get(context).rom
        val enabled = isHotfixEnabled(context, HotfixId.CAMERA_50MP)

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

        // ZinwaOS keeps the real libs in /vendor/lib64/mt6789 (/vendor/lib64/<lib> is a symlink to it), and a bind
        // mount shows up under the resolved path.
        val isLive = VfsManager.isRedirectActive("/vendor/lib64/libmtkcam_3rdparty.mtk.so") ||
            VfsManager.isRedirectActive("/vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so")

        return HotfixItem(
            id = HotfixId.CAMERA_50MP,
            titleRes = R.string.hotfix_camera_title,
            descRes = R.string.hotfix_camera_desc,
            requiresReboot = false,
            status = if (isLive) HotfixStatus.ACTIVE else HotfixStatus.AVAILABLE,
            statusDetail = if (isLive) context.getString(R.string.hotfix_status_active_live) else null,
            isEnabled = enabled,
            isLiveApplied = isLive
        )
    }

    /** Shell lines that move the ISO limit of the built 3rdparty library to 6400 (nothing when [high] is false). */
    private fun isoPatchScript(high: Boolean): String {
        if (!high) return ""
        val lib = "$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so"
        return ISO_LIMIT_SITES.joinToString("\n") { off ->
            "[ -f '$lib' ] && [ \"${'$'}(dd if='$lib' bs=1 skip=$off count=2 2>/dev/null | xxd -p | tr -d ' \\n')\" = 9081 ] && " +
                "echo -n 2083 | xxd -r -p | dd of='$lib' bs=1 seek=$off conv=notrunc 2>/dev/null"
        }
    }

    fun applyCamera50mp(context: Context): Boolean {
        if (!camera50mpSupported(RomProfile.get(context).rom)) return false
        // Re-applying: take the old redirects off first, then rebuild the libs (a stale or half-built copy must not survive).
        removeCameraRedirects()
        RootShell.run("rm -rf '$CAM_DIR/lib'; mkdir -p '$CAM_DIR/lib'")
        AssetInstaller.installAsset(context, "hotfixes/camera_50mp/edits.txt", CAM_EDITS, "644")
        AssetInstaller.installAsset(context, "hotfixes/camera_50mp/imgsensor_isp6s.ko", CAM_KO_PATCHED, "644")
        AssetInstaller.installAsset(context, "hotfixes/camera_50mp/libremosaic_wrapper.so", CAM_SHIM, "644")
        prepareCameraKo(context)

        // Build patched HAL libs using edits.txt if not built yet.
        // We verify the old bytes at the specified offset before patching;
        // this safely applies patches to vendor libs on both LineageOS and ZinwaOS,
        // and skips patching cameraserver on ZinwaOS (which is a 19KB launcher where Camera2 doesn't use CaptureSequencer).
        val buildScript = """
            build_lib() {
                name=${'$'}1; src=${'$'}2/${'$'}1; dst='$CAM_DIR/lib/'${'$'}1; label=${'$'}3
                [ -f "${'$'}src" ] || return 0
                [ -f "${'$'}dst" ] && return 0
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
                chmod 755 "${'$'}dst"; chcon "u:object_r:${'$'}label:s0" "${'$'}dst" 2>/dev/null
            }
            build_lib libmtkcam_metastore.so /vendor/lib64 vendor_file
            build_lib libmtkcam_3rdparty.mtk.so /vendor/lib64 vendor_file
            ${isoPatchScript(isCameraHighIso(context))}
            build_lib libmtkcam_featurepolicy.so /vendor/lib64 vendor_file
            build_lib cameraserver /system/bin cameraserver_exec
            chcon u:object_r:vendor_file:s0 '$CAM_SHIM' 2>/dev/null
        """.trimIndent()
        RootShell.run(buildScript)

        // Apply VFS redirects for vendor HAL libraries
        VfsManager.addRedirect("/vendor/lib64/libmtkcam_metastore.so", "$CAM_DIR/lib/libmtkcam_metastore.so")
        VfsManager.addRedirect("/vendor/lib64/libmtkcam_3rdparty.mtk.so", "$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so")
        VfsManager.addRedirect("/vendor/lib64/libmtkcam_featurepolicy.so", "$CAM_DIR/lib/libmtkcam_featurepolicy.so")
        VfsManager.addRedirect("/vendor/lib64/libremosaic_wrapper.so", CAM_SHIM)

        // On ZinwaOS stock, vendor libraries reside in /vendor/lib64/mt6789/
        val hasMt6789 = RootShell.run("[ -d /vendor/lib64/mt6789 ] && echo yes || echo no").outString.trim() == "yes"
        if (hasMt6789) {
            VfsManager.addRedirect("/vendor/lib64/mt6789/libmtkcam_metastore.so", "$CAM_DIR/lib/libmtkcam_metastore.so")
            VfsManager.addRedirect("/vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so", "$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so")
            VfsManager.addRedirect("/vendor/lib64/mt6789/libmtkcam_featurepolicy.so", "$CAM_DIR/lib/libmtkcam_featurepolicy.so")
            VfsManager.addRedirect("/vendor/lib64/mt6789/libremosaic_wrapper.so", CAM_SHIM)
        }

        // Only redirect cameraserver if it was actually patched
        if (AssetInstaller.fileExists("$CAM_DIR/lib/cameraserver")) {
            VfsManager.addRedirect("/system/bin/cameraserver", "$CAM_DIR/lib/cameraserver")
        }

        // Swap driver
        val swapDriverCmd = """
            stop camerahalserver 2>/dev/null
            stop cameraserver 2>/dev/null
            while pidof camerahalserver >/dev/null; do killall -9 camerahalserver 2>/dev/null; sleep 0.2; done
            while pidof cameraserver >/dev/null; do killall -9 cameraserver 2>/dev/null; sleep 0.2; done
            i=0; while [ "${'$'}(cat /sys/module/imgsensor_isp6s/refcnt 2>/dev/null)" != 0 ] && [ ${'$'}i -lt 20 ]; do sleep 0.2; i=${'$'}((i+1)); done
            $CAM_KO_SWAP
            for i in ${'$'}(seq 1 40); do
                [ -e /dev/seninf ] && [ -e /dev/kd_camera_hw ] && break
                sleep 0.1
            done
            sleep 0.5
            NODES="kd_camera_hw seninf seninf_n3d camera-isp camera-mem camera-dip camera-fdvt camera-rsc camera_eeprom0 camera_eeprom1 camera_eeprom2"
            for d in ${'$'}NODES; do chown system:camera /dev/${'$'}d 2>/dev/null; chmod 0660 /dev/${'$'}d 2>/dev/null; done
            { for i in ${'$'}(seq 1 10); do sleep 1; for d in kd_camera_hw seninf seninf_n3d; do chown system:camera /dev/${'$'}d 2>/dev/null; chmod 0660 /dev/${'$'}d 2>/dev/null; done; done; } &
            start camerahalserver 2>/dev/null
            sleep 1
            start cameraserver 2>/dev/null
        """.trimIndent()
        RootShell.run(swapDriverCmd)

        return VfsManager.isRedirectActive("/vendor/lib64/libmtkcam_3rdparty.mtk.so") ||
                (hasMt6789 && VfsManager.isRedirectActive("/vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so"))
    }

    private fun removeCameraRedirects() {
        VfsManager.removeRedirect("/vendor/lib64/libmtkcam_metastore.so")
        VfsManager.removeRedirect("/vendor/lib64/libmtkcam_3rdparty.mtk.so")
        VfsManager.removeRedirect("/vendor/lib64/libmtkcam_featurepolicy.so")
        VfsManager.removeRedirect("/vendor/lib64/libremosaic_wrapper.so")
        VfsManager.removeRedirect("/vendor/lib64/mt6789/libmtkcam_metastore.so")
        VfsManager.removeRedirect("/vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so")
        VfsManager.removeRedirect("/vendor/lib64/mt6789/libmtkcam_featurepolicy.so")
        VfsManager.removeRedirect("/vendor/lib64/mt6789/libremosaic_wrapper.so")
        VfsManager.removeRedirect("/system/bin/cameraserver")
    }

    fun revertCamera50mp(): Boolean {
        removeCameraRedirects()

        val revertDriverCmd = """
            stop camerahalserver 2>/dev/null
            stop cameraserver 2>/dev/null
            while pidof camerahalserver >/dev/null; do killall -9 camerahalserver 2>/dev/null; sleep 0.2; done
            while pidof cameraserver >/dev/null; do killall -9 cameraserver 2>/dev/null; sleep 0.2; done
            i=0; while [ "${'$'}(cat /sys/module/imgsensor_isp6s/refcnt 2>/dev/null)" != 0 ] && [ ${'$'}i -lt 20 ]; do sleep 0.2; i=${'$'}((i+1)); done
            rmmod imgsensor_isp6s 2>/dev/null
            insmod '$CAM_KO_STOCK' 2>/dev/null
            for i in ${'$'}(seq 1 40); do
                [ -e /dev/seninf ] && [ -e /dev/kd_camera_hw ] && break
                sleep 0.1
            done
            sleep 0.5
            NODES="kd_camera_hw seninf seninf_n3d camera-isp camera-mem camera-dip camera-fdvt camera-rsc camera_eeprom0 camera_eeprom1 camera_eeprom2"
            for d in ${'$'}NODES; do chown system:camera /dev/${'$'}d 2>/dev/null; chmod 0660 /dev/${'$'}d 2>/dev/null; done
            { for i in ${'$'}(seq 1 10); do sleep 1; for d in kd_camera_hw seninf seninf_n3d; do chown system:camera /dev/${'$'}d 2>/dev/null; chmod 0660 /dev/${'$'}d 2>/dev/null; done; done; } &
            start camerahalserver 2>/dev/null
            sleep 1
            start cameraserver 2>/dev/null
        """.trimIndent()
        RootShell.run(revertDriverCmd)

        return !VfsManager.isRedirectActive("/vendor/lib64/libmtkcam_3rdparty.mtk.so") &&
                !VfsManager.isRedirectActive("/vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so")
    }

    // -------------------------------------------------------------------------
    // Camera Samsung A15 ISP tuning port (S5KJN1, selectable Pure / Vivid)
    // -------------------------------------------------------------------------

    private const val NR_DIR = "$HOTFIXES_DIR/camera_a15_tuning"
    private const val NR_LIB_NAME = "s5kjn1_mipi_raw_tuning.so"
    private const val NR_LIB_PATCHED = "$NR_DIR/lib/$NR_LIB_NAME"
    private const val NR_STOCK_SHA256 = "e7ba388e8da485ffdb40b5e33a12d0fcefbd043e1a2ad9276c751fe4186f2265"
    private const val KEY_CAMERA_TUNING_PROFILE = "camera_tuning_profile"
    /** The tuning library lives in /vendor/lib64; on ZinwaOS the real file is under /vendor/lib64/mt6789 (the first is a symlink). */
    private val NR_TARGETS = listOf("/vendor/lib64/$NR_LIB_NAME", "/vendor/lib64/mt6789/$NR_LIB_NAME")

    private fun nrExistingTargets(): List<String> = NR_TARGETS.filter { AssetInstaller.fileExists(it) }

    private fun nrLive(): Boolean = NR_TARGETS.any { VfsManager.isRedirectActive(it) }

    fun getCameraTuningProfile(context: Context): CameraTuningProfile =
        CameraTuningProfile.fromKey(getPrefs(context).getString(KEY_CAMERA_TUNING_PROFILE, null))

    fun setCameraTuningProfile(context: Context, profile: CameraTuningProfile): Boolean {
        getPrefs(context).edit().putString(KEY_CAMERA_TUNING_PROFILE, profile.key).apply()
        if (isHotfixEnabled(context, HotfixId.CAMERA_NR_ISO400) || nrLive()) {
            val ok = applyCameraNrIso400(context)
            reconcileBootScript(context)
            return ok
        }
        return true
    }

    /**
     * Checks that the underlying vendor library matches the exact stock SHA-256 these delta patches were built from.
     * Reads the unredirected target, so call only while the redirect is off.
     */
    private fun nrStockMatches(): Boolean {
        val src = nrExistingTargets().firstOrNull() ?: return false
        val sha = RootShell.run("sha256sum '$src' 2>/dev/null | cut -d' ' -f1").outString.trim().lowercase()
        return sha == NR_STOCK_SHA256
    }

    fun checkCameraNrIso400(context: Context): HotfixItem {
        val profile = getCameraTuningProfile(context)
        val profileLabelRes = when (profile) {
            CameraTuningProfile.A15_PURE -> R.string.hotfix_camnr_profile_pure
            CameraTuningProfile.A15_VIVID -> R.string.hotfix_camnr_profile_vivid
        }
        fun item(status: HotfixStatus, detail: String? = null, live: Boolean = false) = HotfixItem(
            id = HotfixId.CAMERA_NR_ISO400,
            titleRes = R.string.hotfix_camnr_title,
            descRes = R.string.hotfix_camnr_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = isHotfixEnabled(context, HotfixId.CAMERA_NR_ISO400) || live,
            isLiveApplied = live,
            experimental = false
        )
        if (nrExistingTargets().isEmpty()) {
            return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.hotfix_camera_sensor_missing))
        }
        if (!camera50mpSupported(RomProfile.get(context).rom)) {
            return item(HotfixStatus.INCOMPATIBLE, context.getString(R.string.hotfix_camera_incompatible_rom))
        }
        if (nrLive()) {
            val detail = context.getString(
                R.string.hotfix_camnr_active_profile,
                context.getString(profileLabelRes)
            )
            return item(HotfixStatus.ACTIVE, detail, live = true)
        }
        return if (nrStockMatches()) item(HotfixStatus.AVAILABLE)
        else item(HotfixStatus.INCOMPATIBLE, context.getString(R.string.hotfix_camnr_unknown_build))
    }

    private fun restartCameraServices() {
        RootShell.run(
            """
            stop camerahalserver 2>/dev/null
            stop cameraserver 2>/dev/null
            while pidof camerahalserver >/dev/null; do killall -9 camerahalserver 2>/dev/null; sleep 0.2; done
            while pidof cameraserver >/dev/null; do killall -9 cameraserver 2>/dev/null; sleep 0.2; done
            start camerahalserver 2>/dev/null
            sleep 1
            start cameraserver 2>/dev/null
            """.trimIndent()
        )
    }

    private fun removeCameraNrRedirects() = NR_TARGETS.forEach { VfsManager.removeRedirect(it) }

    fun applyCameraNrIso400(context: Context): Boolean {
        if (!camera50mpSupported(RomProfile.get(context).rom)) return false
        removeCameraNrRedirects()
        val src = nrExistingTargets().firstOrNull() ?: return false
        if (!nrStockMatches()) return false

        val profile = getCameraTuningProfile(context)
        val tmpIn = File(context.cacheDir, "jn1_stock.so")
        val tmpOut = File(context.cacheDir, "jn1_patched.so")
        try {
            val copyIn = RootShell.run("cp '$src' '${tmpIn.absolutePath}' && chmod 644 '${tmpIn.absolutePath}'")
            if (!copyIn.success || !tmpIn.exists()) return false

            val stockBytes = tmpIn.readBytes()
            val patchedBytes = context.assets.open(profile.assetPath).use { stream ->
                BinaryPatcher.applyGzipPatch(stockBytes, stream)
            }
            val expectedSha = BinaryPatcher.sha256Hex(patchedBytes)
            tmpOut.writeBytes(patchedBytes)

            val installCmd = """
                rm -rf '$NR_DIR/lib' && mkdir -p '$NR_DIR/lib' &&
                cp '${tmpOut.absolutePath}' '$NR_LIB_PATCHED' &&
                chmod 644 '$NR_LIB_PATCHED' &&
                chcon u:object_r:vendor_file:s0 '$NR_LIB_PATCHED' 2>/dev/null || true
            """.trimIndent()
            if (!RootShell.run(installCmd).success) return false

            val installedSha = RootShell.run("sha256sum '$NR_LIB_PATCHED' 2>/dev/null | cut -d' ' -f1")
                .outString.trim().lowercase()
            if (installedSha != expectedSha) return false
        } catch (e: Exception) {
            Log.e("HotfixController", "Failed to apply ${profile.key} camera tuning", e)
            return false
        } finally {
            tmpIn.delete()
            tmpOut.delete()
        }

        nrExistingTargets().forEach { VfsManager.addRedirect(it, NR_LIB_PATCHED) }
        restartCameraServices()
        return nrLive()
    }

    fun revertCameraNrIso400(): Boolean {
        removeCameraNrRedirects()
        restartCameraServices()
        return !nrLive()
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

    fun checkProximityFix(context: Context): HotfixItem {
        val state = ProximityFixController.inspect()
        fun item(status: HotfixStatus, detail: String? = null, live: Boolean = false) = HotfixItem(
            id = HotfixId.PROXIMITY_FIX,
            titleRes = R.string.hotfix_prox_fix_title,
            descRes = R.string.hotfix_prox_fix_desc,
            requiresReboot = false,
            status = status,
            statusDetail = detail,
            isEnabled = isHotfixEnabled(context, HotfixId.PROXIMITY_FIX) || live,
            isLiveApplied = live
        )
        if (!state.supported && !state.liveLoaded) {
            return item(HotfixStatus.NOT_APPLICABLE, context.getString(R.string.prox_unavailable))
        }
        if (state.liveLoaded) {
            val detail = if (state.standaloneModuleInstalled && !state.toolboxApplied) {
                context.getString(R.string.hotfix_prox_fix_ksu_active)
            } else {
                context.getString(R.string.hotfix_prox_fix_live_active)
            }
            return item(HotfixStatus.ACTIVE, detail, live = true)
        }
        return item(HotfixStatus.AVAILABLE)
    }

    fun applyProximityFix(context: Context): Boolean =
        ProximityFixController.applyFix(context)

    fun revertProximityFix(): Boolean =
        ProximityFixController.revertFix()

    // -------------------------------------------------------------------------
    // Universal Controller API
    // -------------------------------------------------------------------------

    fun getAllHotfixes(context: Context): List<HotfixItem> {
        return listOf(
            checkTouchCalibration(context),
            checkProximityFix(context),
            checkBtAudio(context),
            checkCamera50mp(context),
            checkKeymintTee(context),
            checkVectorDex2oat(context),
            checkJl10MountHide(context),
            checkCameraNrIso400(context)
        )
    }

    fun toggleHotfix(context: Context, id: HotfixId, enable: Boolean): Boolean {
        if ((id == HotfixId.CAMERA_50MP || id == HotfixId.CAMERA_NR_ISO400) && enable &&
            !camera50mpSupported(RomProfile.get(context).rom)) {
            setHotfixEnabled(context, id, false)
            return false
        }
        setHotfixEnabled(context, id, enable)
        val success = if (enable) {
            when (id) {
                HotfixId.BT_AUDIO -> applyBtAudio()
                HotfixId.KEYMINT_TEE -> applyKeymintTee(context)
                HotfixId.VECTOR_DEX2OAT -> applyVectorDex2oat()
                HotfixId.JL10_MOUNT_HIDE -> applyJl10MountHide(context)
                HotfixId.CAMERA_50MP -> applyCamera50mp(context)
                HotfixId.CAMERA_NR_ISO400 -> applyCameraNrIso400(context)
                HotfixId.TOUCH_CALIBRATION -> applyTouchCalibration(context)
                HotfixId.PROXIMITY_FIX -> applyProximityFix(context)
            }
        } else {
            when (id) {
                HotfixId.BT_AUDIO -> revertBtAudio()
                HotfixId.KEYMINT_TEE -> revertKeymintTee(context)
                HotfixId.VECTOR_DEX2OAT -> revertVectorDex2oat()
                HotfixId.JL10_MOUNT_HIDE -> revertJl10MountHide(context)
                HotfixId.CAMERA_50MP -> revertCamera50mp()
                HotfixId.CAMERA_NR_ISO400 -> revertCameraNrIso400()
                HotfixId.TOUCH_CALIBRATION -> revertTouchCalibration()
                HotfixId.PROXIMITY_FIX -> revertProximityFix()
            }
        }
        reconcileBootScript(context)
        return success
    }

    /**
     * Reconciles the boot script in /data/adb/service.d so that enabled hotfixes
     * are persistently and cleanly injected on every boot without standalone modules.
     */
    fun reconcileBootScript(context: Context) {
        val oneEuro = TouchCalibrationController.isOneEuroCustomEnabled(context)
        val anyEnabled = oneEuro || HotfixId.entries.any {
            it != HotfixId.TOUCH_CALIBRATION && isHotfixEnabled(context, it)
        }
        if (!anyEnabled) {
            RootShell.run("rm -f '$BOOT_SCRIPT'")
            return
        }

        val rom = RomProfile.get(context).rom
        val btAudio = isHotfixEnabled(context, HotfixId.BT_AUDIO) && rom == Rom.LINEAGE
        val cam = isHotfixEnabled(context, HotfixId.CAMERA_50MP) && camera50mpSupported(rom)
        val keymint = isHotfixEnabled(context, HotfixId.KEYMINT_TEE)
        val vector = isHotfixEnabled(context, HotfixId.VECTOR_DEX2OAT)
        val jl10 = isHotfixEnabled(context, HotfixId.JL10_MOUNT_HIDE)
        val camNr = isHotfixEnabled(context, HotfixId.CAMERA_NR_ISO400) && camera50mpSupported(rom)
        val proxFix = isHotfixEnabled(context, HotfixId.PROXIMITY_FIX)

        val script = StringBuilder()
        script.appendLine("#!/system/bin/sh")
        script.appendLine("# Generated by Q25 Toolbox - System Hotfixes Boot Service")
        script.appendLine("HM=/data/adb/modules/hybrid_mount/hybrid-mount")
        script.appendLine("[ -x \"\$HM\" ] && \"\$HM\" vfs load >/dev/null 2>&1")
        script.appendLine()

        if (vector) {
            script.appendLine("# Vector dex2oat VFS redirect & unmount (hidden from all namespaces including zygote_next)")
            script.appendLine("if [ -f '$VECTOR_DEX2OAT_32' ]; then")
            script.appendLine("    if [ -x \"\$HM\" ]; then")
            script.appendLine("        \"\$HM\" vfs rule add '$DEX2OAT_32' '$VECTOR_DEX2OAT_32' >/dev/null 2>&1")
            script.appendLine("        \"\$HM\" vfs rule add '$DEX2OAT_64' '$VECTOR_DEX2OAT_64' >/dev/null 2>&1")
            script.appendLine("        umount -l '$DEX2OAT_32' 2>/dev/null")
            script.appendLine("        umount -l '$DEX2OAT_64' 2>/dev/null")
            script.appendLine("        { for i in ${'$'}(seq 1 30); do sleep 2; umount -l '$DEX2OAT_32' 2>/dev/null; umount -l '$DEX2OAT_64' 2>/dev/null; ! grep -q dex2oat /proc/mounts && break; done; } &")
            script.appendLine("    fi")
            script.appendLine("fi")
            script.appendLine("KSUD=/data/adb/ksud")
            script.appendLine("if [ -x \"\$KSUD\" ]; then")
            script.appendLine("    \"\$KSUD\" feature set kernel_umount 1 >/dev/null 2>&1")
            script.appendLine("    \"\$KSUD\" kernel umount add '$DEX2OAT_32' >/dev/null 2>&1")
            script.appendLine("    \"\$KSUD\" kernel umount add '$DEX2OAT_64' >/dev/null 2>&1")
            script.appendLine("fi")
            script.appendLine()
        }

        if (jl10) {
            // The module re-creates its bind mounts every boot (post-fs-data); this runs after it. The script is
            // idempotent ("already hidden" / "nothing mounted"), so two later passes just catch a late mount.
            script.appendLine("# John Launcher (JL10) mount hide: VFS rules + unmount, see jl10_hide.sh")
            script.appendLine("if [ -f '$JL10_SCRIPT' ]; then")
            script.appendLine("    sh '$JL10_SCRIPT' apply >/dev/null 2>&1")
            script.appendLine("    { for i in 1 2; do sleep 20; sh '$JL10_SCRIPT' apply >/dev/null 2>&1; done; } &")
            script.appendLine("fi")
            script.appendLine()
        }

        if (btAudio) {
            script.appendLine("# Bluetooth Audio Fix")
            script.appendLine("if [ -f '$BT_AUDIO_PATCHED' ]; then")
            script.appendLine("    if [ -x \"\$HM\" ]; then")
            script.appendLine("        \"\$HM\" vfs rule add '$BT_AUDIO_TARGET' '$BT_AUDIO_PATCHED' >/dev/null 2>&1")
            script.appendLine("    else")
            script.appendLine("        mount --bind '$BT_AUDIO_PATCHED' '$BT_AUDIO_TARGET'")
            script.appendLine("    fi")
            script.appendLine("fi")
            script.appendLine()
        }

        if (cam) {
            script.appendLine("# Camera 50 MP Fix")
            script.appendLine("if [ -f '$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so' ]; then")
            script.appendLine("    if [ -x \"\$HM\" ]; then")
            script.appendLine("        \"\$HM\" vfs rule add /vendor/lib64/libmtkcam_metastore.so '$CAM_DIR/lib/libmtkcam_metastore.so' >/dev/null 2>&1")
            script.appendLine("        \"\$HM\" vfs rule add /vendor/lib64/libmtkcam_3rdparty.mtk.so '$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so' >/dev/null 2>&1")
            script.appendLine("        \"\$HM\" vfs rule add /vendor/lib64/libmtkcam_featurepolicy.so '$CAM_DIR/lib/libmtkcam_featurepolicy.so' >/dev/null 2>&1")
            script.appendLine("        \"\$HM\" vfs rule add /vendor/lib64/libremosaic_wrapper.so '$CAM_SHIM' >/dev/null 2>&1")
            script.appendLine("        if [ -d /vendor/lib64/mt6789 ]; then")
            script.appendLine("            \"\$HM\" vfs rule add /vendor/lib64/mt6789/libmtkcam_metastore.so '$CAM_DIR/lib/libmtkcam_metastore.so' >/dev/null 2>&1")
            script.appendLine("            \"\$HM\" vfs rule add /vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so '$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so' >/dev/null 2>&1")
            script.appendLine("            \"\$HM\" vfs rule add /vendor/lib64/mt6789/libmtkcam_featurepolicy.so '$CAM_DIR/lib/libmtkcam_featurepolicy.so' >/dev/null 2>&1")
            script.appendLine("            \"\$HM\" vfs rule add /vendor/lib64/mt6789/libremosaic_wrapper.so '$CAM_SHIM' >/dev/null 2>&1")
            script.appendLine("        fi")
            script.appendLine("        [ -f '$CAM_DIR/lib/cameraserver' ] && \"\$HM\" vfs rule add /system/bin/cameraserver '$CAM_DIR/lib/cameraserver' >/dev/null 2>&1")
            script.appendLine("    else")
            script.appendLine("        mount --bind '$CAM_DIR/lib/libmtkcam_metastore.so' /vendor/lib64/libmtkcam_metastore.so")
            script.appendLine("        mount --bind '$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so' /vendor/lib64/libmtkcam_3rdparty.mtk.so")
            script.appendLine("        mount --bind '$CAM_DIR/lib/libmtkcam_featurepolicy.so' /vendor/lib64/libmtkcam_featurepolicy.so")
            script.appendLine("        mount --bind '$CAM_SHIM' /vendor/lib64/libremosaic_wrapper.so")
            script.appendLine("        if [ -d /vendor/lib64/mt6789 ]; then")
            script.appendLine("            mount --bind '$CAM_DIR/lib/libmtkcam_metastore.so' /vendor/lib64/mt6789/libmtkcam_metastore.so")
            script.appendLine("            mount --bind '$CAM_DIR/lib/libmtkcam_3rdparty.mtk.so' /vendor/lib64/mt6789/libmtkcam_3rdparty.mtk.so")
            script.appendLine("            mount --bind '$CAM_DIR/lib/libmtkcam_featurepolicy.so' /vendor/lib64/mt6789/libmtkcam_featurepolicy.so")
            script.appendLine("            mount --bind '$CAM_SHIM' /vendor/lib64/mt6789/libremosaic_wrapper.so")
            script.appendLine("        fi")
            script.appendLine("        [ -f '$CAM_DIR/lib/cameraserver' ] && mount --bind '$CAM_DIR/lib/cameraserver' /system/bin/cameraserver")
            script.appendLine("    fi")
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

        if (camNr) {
            script.appendLine("# Samsung A15 camera ISP tuning (Pure / Vivid): redirect the patched tuning library")
            script.appendLine("if [ -f '$NR_LIB_PATCHED' ]; then")
            script.appendLine("    if [ -x \"\$HM\" ]; then")
            script.appendLine("        \"\$HM\" vfs rule add '/vendor/lib64/$NR_LIB_NAME' '$NR_LIB_PATCHED' >/dev/null 2>&1")
            script.appendLine("        [ -d /vendor/lib64/mt6789 ] && \"\$HM\" vfs rule add '/vendor/lib64/mt6789/$NR_LIB_NAME' '$NR_LIB_PATCHED' >/dev/null 2>&1")
            script.appendLine("    else")
            script.appendLine("        mount --bind '$NR_LIB_PATCHED' '/vendor/lib64/$NR_LIB_NAME'")
            script.appendLine("        [ -d /vendor/lib64/mt6789 ] && mount --bind '$NR_LIB_PATCHED' '/vendor/lib64/mt6789/$NR_LIB_NAME'")
            script.appendLine("    fi")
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

        if (proxFix) {
            script.appendLine(ProximityFixController.buildBootSnippet())
            script.appendLine()
        }

        val tmpFile = File(context.filesDir, "q25_hotfixes_boot.sh")
        tmpFile.writeText(script.toString())
        RootShell.run("mkdir -p /data/adb/service.d && cp '${tmpFile.absolutePath}' '$BOOT_SCRIPT' && chmod 755 '$BOOT_SCRIPT'")
    }
}
