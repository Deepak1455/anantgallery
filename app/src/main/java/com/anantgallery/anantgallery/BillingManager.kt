package com.anantgallery.anantgallery

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.acknowledgePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

@Suppress("unused")
class BillingManager private constructor(context: Context) {

    private val applicationContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isProUser = MutableStateFlow(false)
    val isProUser: StateFlow<Boolean> = _isProUser.asStateFlow()

    private val _productDetailsList = MutableStateFlow<List<ProductDetails>>(emptyList())
    val productDetailsList: StateFlow<List<ProductDetails>> = _productDetailsList.asStateFlow()

    private val _isBillingClientReady = MutableStateFlow(false)
    val isBillingClientReady: StateFlow<Boolean> = _isBillingClientReady.asStateFlow()

    private val _billingResultEvent = MutableSharedFlow<Pair<Int, String>>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val billingResultEvent: SharedFlow<Pair<Int, String>> = _billingResultEvent.asSharedFlow()

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        try {
            when (billingResult.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    purchases?.forEach { handlePurchase(it) }
                }
                BillingClient.BillingResponseCode.USER_CANCELED -> {
                    Log.d(TAG, "Purchase canceled by user")
                    emitBillingEvent(billingResult.responseCode, "Purchase canceled")
                }
                else -> {
                    Log.e(TAG, "Purchase failed: ${billingResult.debugMessage}")
                    emitBillingEvent(billingResult.responseCode, billingResult.debugMessage)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling purchases update: ${e.localizedMessage}", e)
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(applicationContext)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    init {
        startConnection()
    }

    fun startConnection(onConnected: (() -> Unit)? = null) {
        if (billingClient.isReady) {
            _isBillingClientReady.value = true
            onConnected?.let { callback ->
                scope.launch(Dispatchers.Main) { callback() }
            }
            return
        }

        try {
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        Log.d(TAG, "Billing Setup Successful")
                        _isBillingClientReady.value = true
                        queryProductDetails()
                        queryPurchases()
                        onConnected?.let { callback ->
                            scope.launch(Dispatchers.Main) { callback() }
                        }
                    } else {
                        Log.e(TAG, "Billing Setup Failed: ${billingResult.debugMessage}")
                        _isBillingClientReady.value = false
                    }
                }

                override fun onBillingServiceDisconnected() {
                    Log.w(TAG, "Billing Service Disconnected. Retrying connection...")
                    _isBillingClientReady.value = false
                    scope.launch {
                        delay(3.seconds)
                        startConnection()
                    }
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error starting billing connection: ${e.localizedMessage}", e)
        }
    }

    fun queryProductDetails() {
        scope.launch {
            try {
                if (!billingClient.isReady) return@launch

                val productList = ALL_SUBS.map { productId ->
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(productId)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                }

                val params = QueryProductDetailsParams.newBuilder()
                    .setProductList(productList)
                    .build()

                val productDetailsResult = billingClient.queryProductDetails(params)
                if (productDetailsResult.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    val detailsList = productDetailsResult.productDetailsList ?: emptyList()
                    Log.d(TAG, "Fetched ${detailsList.size} subscription products")
                    _productDetailsList.value = detailsList
                } else {
                    Log.e(TAG, "Failed to query product details: ${productDetailsResult.billingResult.debugMessage}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying product details: ${e.localizedMessage}", e)
            }
        }
    }

    fun queryPurchases() {
        scope.launch {
            try {
                if (!billingClient.isReady) return@launch

                val params = QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()

                val purchasesResult = billingClient.queryPurchasesAsync(params)
                if (purchasesResult.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    var hasPro = false
                    for (purchase in purchasesResult.purchasesList) {
                        if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                            hasPro = true
                            if (!purchase.isAcknowledged) {
                                acknowledgePurchase(purchase)
                            }
                        }
                    }
                    _isProUser.value = hasPro
                } else {
                    Log.e(TAG, "Error querying purchases: ${purchasesResult.billingResult.debugMessage}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying purchases: ${e.localizedMessage}", e)
            }
        }
    }

    fun launchBillingFlow(activity: Activity, productDetails: ProductDetails): BillingResult? {
        return try {
            val offerToken = productDetails.subscriptionOfferDetails?.firstOrNull()?.offerToken ?: ""
            val productDetailsParamsList = listOf(
                BillingFlowParams.ProductDetailsParams.newBuilder()
                    .setProductDetails(productDetails)
                    .apply {
                        if (offerToken.isNotEmpty()) {
                            setOfferToken(offerToken)
                        }
                    }
                    .build()
            )

            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(productDetailsParamsList)
                .build()

            billingClient.launchBillingFlow(activity, flowParams)
        } catch (e: Exception) {
            Log.e(TAG, "Error launching billing flow: ${e.localizedMessage}", e)
            null
        }
    }

    fun launchBillingFlowForProductId(activity: Activity, productId: String) {
        scope.launch(Dispatchers.Main) {
            try {
                val details = _productDetailsList.value.firstOrNull { it.productId == productId }
                if (details != null) {
                    launchBillingFlow(activity, details)
                } else {
                    withContext(Dispatchers.IO) {
                        queryProductDetails()
                    }
                    emitBillingEvent(-1, "Subscription details loading. Please try again.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in launchBillingFlowForProductId: ${e.localizedMessage}", e)
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        scope.launch {
            try {
                when (purchase.purchaseState) {
                    Purchase.PurchaseState.PURCHASED -> {
                        _isProUser.value = true
                        if (!purchase.isAcknowledged) {
                            acknowledgePurchase(purchase)
                        } else {
                            emitBillingEvent(BillingClient.BillingResponseCode.OK, "Purchase successful & verified")
                        }
                    }
                    Purchase.PurchaseState.PENDING -> {
                        Log.d(TAG, "Purchase is pending completion")
                        emitBillingEvent(BillingClient.BillingResponseCode.OK, "Purchase pending")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling purchase: ${e.localizedMessage}", e)
            }
        }
    }

    private suspend fun acknowledgePurchase(purchase: Purchase) {
        try {
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()

            val billingResult = billingClient.acknowledgePurchase(params)
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                Log.d(TAG, "Purchase acknowledged successfully")
                _isProUser.value = true
                emitBillingEvent(BillingClient.BillingResponseCode.OK, "Pro VIP Unlocked!")
            } else {
                Log.e(TAG, "Failed to acknowledge purchase: ${billingResult.debugMessage}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error acknowledging purchase: ${e.localizedMessage}", e)
        }
    }

    private fun emitBillingEvent(code: Int, message: String) {
        _billingResultEvent.tryEmit(Pair(code, message))
    }

    companion object {
        const val TAG = "BillingManager"

        const val SUBS_1_MONTH = "anant_pro_1month"
        const val SUBS_3_MONTHS = "anant_pro_3months"
        const val SUBS_6_MONTHS = "anant_pro_6months"
        const val SUBS_1_YEAR = "anant_pro_1year"

        val ALL_SUBS = listOf(SUBS_1_MONTH, SUBS_3_MONTHS, SUBS_6_MONTHS, SUBS_1_YEAR)

        @Volatile
        private var instance: BillingManager? = null

        fun getInstance(context: Context): BillingManager {
            return instance ?: synchronized(this) {
                instance ?: BillingManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
