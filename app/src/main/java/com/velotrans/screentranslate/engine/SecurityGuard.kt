package com.velotrans.screentranslate.engine

import java.util.Locale

data class SecurityCheckResult(
    val isBlocked: Boolean,
    val reason: String? = null
)

/**
 * Multi-layer security detector that automatically rejects & halts translation
 * whenever a banking, e-wallet, crypto, government ID, authenticator, password manager,
 * or sensitive credential/PIN/biometric screen is active.
 */
object SecurityGuard {

    private val KNOWN_SENSITIVE_PACKAGES: Set<String> = setOf(
        // Vietnamese Major Banks
        "com.VCB",
        "com.vcb.digibank",
        "vn.com.techcombank.bb.app",
        "com.techcombank.business",
        "com.vnpay.bidv",
        "com.bidv.smartbanking",
        "com.mbmobile",
        "com.mbbank.biz",
        "com.vnpay.vpbankonline",
        "com.vpbank.neo",
        "mobile.acb.com.vn",
        "com.tpb.mb.gprsandroid",
        "com.tpb.biz",
        "com.vnpay.Agribank3g",
        "com.vietinbank.ipay",
        "com.sacombank.ewallet",
        "com.sacombank.mpay",
        "com.sacombank.sbpay",
        "com.vib.myvib2",
        "com.vib.myvib",
        "com.vnpay.hdbank",
        "vn.com.ocb.omni",
        "vn.com.ocb.omni4",
        "vn.com.msb.smartBanking",
        "vn.shb.mbanking",
        "vn.com.seabank.mb1",
        "com.vnpay.eximbank",
        "com.vnpay.namabank",
        "com.vnpay.abbank",
        "com.vnpay.bacabank",
        "com.vnpay.vietbank",
        "com.vnpay.scb",
        "com.vnpay.pvcombank",
        "com.vnpay.saigonbank",
        "com.vnpay.kienlongbank",
        "com.vnpay.co-opbank",
        "com.vnpay.baovietbank",
        "com.vnpay.lpbank",
        "com.lienvietpostbank.lpb",
        "xyz.be.cake",
        "io.lifestyle.plus", // Timo
        "vn.tnex.consumer",
        "vn.uob.tmrw",
        "com.shinhan.global.vn.bank",
        "com.wooribank.smart.vn",
        "com.hsbc.hsbcvietnam",
        "com.scb.retail.vn",

        // Vietnamese E-Wallets & Payments
        "com.mservice.momotransfer",
        "vn.com.vng.zalopay",
        "vn.vnpay.wallet",
        "com.beeasy.toppay", // ShopeePay
        "com.bplus.vtpay", // Viettel Money
        "com.vnptit.vnptpay",
        "vn.payoo.payoo",
        "com.vtc.vtcpay",
        "vn.finhay.finhay",
        "com.tcbs.tcinvest",
        "com.ssi.iboard",
        "com.vps.smartone",

        // Government / Digital Identity
        "com.vnid",
        "vn.gov.vneid",
        "com.etax.icanhan",
        "com.vss.vssid",

        // Global Banking & Payments
        "com.paypal.android.p2pmobile",
        "com.transferwise.android",
        "com.revolut.revolut",
        "com.chase.sig.android",
        "com.infonow.bofa",
        "com.wf.wellsfargomobile",
        "com.citi.citimobile",
        "com.konylabs.capitalone",
        "com.squareup.cash",
        "com.venmo",
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.samsung.android.spay",
        "com.alipay.android.app",
        "com.stripe.android.dashboard",

        // Crypto Wallets & Exchanges
        "com.binance.dev",
        "com.okinc.okex.gp",
        "com.coinbase.android",
        "io.metamask",
        "com.wallet.crypto.trustapp",
        "com.bybit.app",
        "com.kubi.kucoin",
        "com.bitget.exchange",
        "com.ledger.live",
        "app.phantom",

        // Authenticators, Password Managers & Security Vaults
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.authy.authy",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.x8bit.bitwarden",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "keepass2android.keepass2android",
        "com.kunzisoft.keepass.free",
        "com.proton.pass.android",
        "com.samsung.android.samsungpass",
        "com.duosecurity.duomobile",
        "com.okta.android.auth",
        "com.yubico.yubioath"
    )

    private val PACKAGE_KEYWORDS: List<String> = listOf(
        "bank",
        "banking",
        "ebank",
        "mbank",
        "digibank",
        "smartotp",
        "softotp",
        ".otp",
        "vnpay",
        "zalopay",
        "shopeepay",
        "ewallet",
        "wallet",
        "momo",
        "authenticator",
        "authy",
        "keepass",
        "1password",
        "onepassword",
        "bitwarden",
        "lastpass",
        "dashlane",
        "passkey",
        "passwordmanager",
        "vneid",
        "etax",
        "binance",
        "coinbase",
        "metamask",
        "trustapp",
        "securities",
        "smartone",
        "ibanking"
    )

    private val LABEL_KEYWORDS: List<String> = listOf(
        "ngân hàng",
        "bank",
        "banking",
        "ví điện tử",
        "smart otp",
        "soft otp",
        "authenticator",
        "password",
        "vneid",
        "etax",
        "chứng khoán",
        "wallet",
        "pay"
    )

    private val SENSITIVE_ACTIVITY_MARKERS: List<String> = listOf(
        "biometric",
        "keyguard",
        "lockscreen",
        "confirmdevicecredential",
        "pinentry",
        "pinverify",
        "otpverify",
        "smartotp",
        "passcode",
        "password",
        "unlock",
        "credential"
    )

    fun checkPackage(
        packageName: String?,
        appLabel: String? = null,
        userBlockedPackages: Set<String> = emptySet()
    ): SecurityCheckResult {
        if (packageName.isNullOrBlank()) return SecurityCheckResult(false)

        if (packageName in userBlockedPackages) {
            return SecurityCheckResult(true, "Ứng dụng trong danh sách khóa bảo mật của bạn")
        }

        if (packageName in KNOWN_SENSITIVE_PACKAGES) {
            return SecurityCheckResult(true, "Ứng dụng Ngân hàng / Bảo mật cao")
        }

        val lowerPkg = packageName.lowercase(Locale.ROOT)
        for (keyword in PACKAGE_KEYWORDS) {
            if (lowerPkg.contains(keyword)) {
                return SecurityCheckResult(true, "Phát hiện ứng dụng Tài chính / Bảo mật ($keyword)")
            }
        }

        if (!appLabel.isNullOrBlank()) {
            val lowerLabel = appLabel.lowercase(Locale.ROOT)
            for (keyword in LABEL_KEYWORDS) {
                // Avoid matching generic "pay" inside words like "display" or "player"
                val matched = if (keyword == "pay" || keyword == "bank") {
                    Regex("\\b${Regex.escape(keyword)}\\b").containsMatchIn(lowerLabel)
                } else {
                    lowerLabel.contains(keyword)
                }
                if (matched) {
                    return SecurityCheckResult(true, "Phát hiện ứng dụng Bảo mật / Ngân hàng")
                }
            }
        }

        return SecurityCheckResult(false)
    }

    /**
     * Checks live runtime screen signals (activity class name, password inputs, biometric/PIN prompts).
     */
    fun checkRuntimeScreen(
        packageName: String?,
        className: String?,
        hasPasswordFieldVisible: Boolean,
        isWindowSecureFlag: Boolean = false
    ): SecurityCheckResult {
        if (isWindowSecureFlag) {
            return SecurityCheckResult(true, "Màn hình được bảo vệ chống chụp (FLAG_SECURE)")
        }
        if (hasPasswordFieldVisible) {
            return SecurityCheckResult(true, "Đang hiển thị ô nhập mật khẩu / PIN")
        }
        if (!className.isNullOrBlank()) {
            val lowerClass = className.lowercase(Locale.ROOT)
            for (marker in SENSITIVE_ACTIVITY_MARKERS) {
                if (lowerClass.contains(marker)) {
                    return SecurityCheckResult(true, "Màn hình xác thực bảo mật / sinh trắc học")
                }
            }
        }
        if (packageName == "com.android.systemui" && className?.contains("Keyguard", ignoreCase = true) == true) {
            return SecurityCheckResult(true, "Màn hình khóa hệ thống")
        }
        return SecurityCheckResult(false)
    }
}
