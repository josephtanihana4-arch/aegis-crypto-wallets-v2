package com.aegis.wallet.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.aegis.wallet.ui.R

@DrawableRes
fun payMeGateMethodLogoRes(key: String): Int = when (key.lowercase()) {
    "crypto" -> R.drawable.ic_pmg_crypto
    "stripe" -> R.drawable.ic_pmg_stripe
    "creditcard" -> R.drawable.ic_pmg_creditcard
    "transak" -> R.drawable.ic_pmg_transak
    "coinbase" -> R.drawable.ic_pmg_coinbase
    "skrill" -> R.drawable.ic_pmg_skrill
    "paypal" -> R.drawable.ic_pmg_paypal
    "robinhood" -> R.drawable.ic_pmg_robinhood
    "revolut" -> R.drawable.ic_pmg_revolut
    "topper" -> R.drawable.ic_pmg_topper
    "googlepay" -> R.drawable.ic_pmg_googlepay
    "applepay" -> R.drawable.ic_pmg_applepay
    "binance" -> R.drawable.ic_pmg_binance
    "banxa" -> R.drawable.ic_pmg_banxa
    "blockchaincom" -> R.drawable.ic_pmg_blockchaincom
    "particle" -> R.drawable.ic_pmg_particle
    "cashapp" -> R.drawable.ic_pmg_cashapp
    "venmo" -> R.drawable.ic_pmg_venmo
    "sardine" -> R.drawable.ic_pmg_sardine
    "interac" -> R.drawable.ic_pmg_interac
    "changenow" -> R.drawable.ic_provider_changenow
    "moonpay" -> R.drawable.ic_provider_moonpay
    "blockchain" -> R.drawable.ic_provider_blockchain
    else -> R.drawable.ic_provider_paymegate
}

@Composable
fun ProviderLogoIcon(
    key: String,
    contentDescription: String? = null,
    sizeDp: Int = 18,
    modifier: Modifier = Modifier
) {
    Image(
        painter = painterResource(id = payMeGateMethodLogoRes(key)),
        contentDescription = contentDescription,
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(4.dp))
    )
}
