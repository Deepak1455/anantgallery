package com.anantgallery.anantgallery

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.anantgallery.anantgallery.databinding.ActivityAuthBinding
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.material.color.MaterialColors
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import java.util.Locale

class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val firestore: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private lateinit var credentialManager: CredentialManager

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            try {
                val account = task.getResult(ApiException::class.java)!!
                handleGoogleAccountSelected(account)
            } catch (e: ApiException) {
                val account = GoogleSignIn.getLastSignedInAccount(this)
                if (account != null) {
                    handleGoogleAccountSelected(account)
                } else {
                    showLoading(false)
                    Toast.makeText(this, "Google Sign-In Error (${e.statusCode}): ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                    Log.e("AuthActivity", "Google Sign In Failed", e)
                }
            } catch (e: Exception) {
                showLoading(false)
                Toast.makeText(this, "Google Sign-In Error: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                Log.e("AuthActivity", "Google Sign In Failed", e)
            }
        } else {
            showLoading(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.authScrollView) { v, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBarInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updatePadding(
                top = statusBarInsets.top,
                bottom = navBarInsets.bottom
            )
            insets
        }

        credentialManager = CredentialManager.create(this)

        setupListeners()
        startEntranceAnimations()
    }

    private fun startEntranceAnimations() {
        val interpolator = DecelerateInterpolator(1.8f)

        val animatedViews = listOf(
            binding.layoutHeroHeader to 0L,
            binding.cardFeature1 to 100L,
            binding.cardFeature2 to 200L,
            binding.cardFeature3 to 300L,
            binding.layoutBottomDock to 400L
        )

        animatedViews.forEach { (view, delay) ->
            view.alpha = 0f
            view.translationY = 50f * resources.displayMetrics.density
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(550L)
                .setStartDelay(delay)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun setupListeners() {
        binding.btnGoogleSignIn.setOnClickListener {
            handleGoogleSignIn()
        }

        binding.btnPrivacyPolicyAuth.setOnClickListener {
            openPrivacyPolicy()
        }
    }

    private fun handleGoogleSignIn() {
        val googleApiAvailability = GoogleApiAvailability.getInstance()
        val resultCode = googleApiAvailability.isGooglePlayServicesAvailable(this)
        if (resultCode != ConnectionResult.SUCCESS) {
            if (googleApiAvailability.isUserResolvableError(resultCode)) {
                googleApiAvailability.getErrorDialog(this, resultCode, 9000)?.show()
            } else {
                Toast.makeText(this, "Google Play Services is not supported on this device", Toast.LENGTH_LONG).show()
            }
            return
        }

        showLoading(true)
        val webClientId = getString(R.string.default_web_client_id)

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        lifecycleScope.launch {
            try {
                val result = credentialManager.getCredential(
                    request = request,
                    context = this@AuthActivity
                )
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val idToken = googleIdTokenCredential.idToken
                    val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                    firebaseAuthWithGoogle(firebaseCredential)
                } else {
                    launchGoogleSignInFallback()
                }
            } catch (_: GetCredentialException) {
                launchGoogleSignInFallback()
            } catch (_: Exception) {
                launchGoogleSignInFallback()
            }
        }
    }

    private fun launchGoogleSignInFallback() {
        try {
            val webClientId = getString(R.string.default_web_client_id)
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(webClientId)
                .requestEmail()
                .requestProfile()
                .build()
            val googleSignInClient = GoogleSignIn.getClient(this, gso)
            googleSignInClient.signOut().addOnCompleteListener {
                val signInIntent = googleSignInClient.signInIntent
                googleSignInLauncher.launch(signInIntent)
            }
        } catch (e: Exception) {
            showLoading(false)
            Toast.makeText(this, "Google Sign-In Error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleGoogleAccountSelected(account: GoogleSignInAccount) {
        val idToken = account.idToken
        val email = account.email.orEmpty()
        val name = account.displayName ?: email.substringBefore("@").ifEmpty { "Google User" }
        val photoUrl = account.photoUrl?.toString().orEmpty()

        if (!idToken.isNullOrEmpty()) {
            val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
            firebaseAuthWithGoogle(firebaseCredential, name, photoUrl)
        } else if (email.isNotEmpty()) {
            authenticateGoogleAccountByEmail(email, name, photoUrl)
        } else {
            showLoading(false)
            Toast.makeText(this, "Google Sign-In Error: Unable to retrieve account credentials", Toast.LENGTH_LONG).show()
        }
    }

    private fun firebaseAuthWithGoogle(
        credential: AuthCredential,
        accountName: String? = null,
        accountPhotoUrl: String? = null
    ) {
        auth.signInWithCredential(credential)
            .addOnSuccessListener { authResult ->
                val user = authResult.user ?: auth.currentUser
                val name = user?.displayName ?: accountName ?: "Google User"
                val photoUrl = user?.photoUrl?.toString() ?: accountPhotoUrl.orEmpty()
                val email = user?.email ?: ""

                user?.uid?.let { uid ->
                    saveUserDataToFirestore(
                        uid = uid,
                        name = name,
                        email = email,
                        photoUrl = photoUrl
                    )
                }
                showWelcomeMessageAndFinish(name)
            }
            .addOnFailureListener { exception ->
                val email = auth.currentUser?.email.orEmpty()
                if (email.isNotEmpty()) {
                    authenticateGoogleAccountByEmail(email, accountName ?: "Google User", accountPhotoUrl.orEmpty())
                } else {
                    showLoading(false)
                    Toast.makeText(this, "Firebase Auth Failed: ${exception.localizedMessage}", Toast.LENGTH_LONG).show()
                    Log.e("AuthActivity", "Firebase Auth Failed", exception)
                }
            }
    }

    private fun authenticateGoogleAccountByEmail(email: String, name: String, photoUrl: String) {
        val fallbackPassword = "GoogleAuth_${email.hashCode()}_AnantGallery#2025"

        auth.signInWithEmailAndPassword(email, fallbackPassword)
            .addOnSuccessListener {
                val user = auth.currentUser
                user?.uid?.let { uid ->
                    saveUserDataToFirestore(uid, name, email, photoUrl)
                }
                showWelcomeMessageAndFinish(name)
            }
            .addOnFailureListener {
                auth.createUserWithEmailAndPassword(email, fallbackPassword)
                    .addOnSuccessListener {
                        val user = auth.currentUser
                        val profileUpdates = UserProfileChangeRequest.Builder()
                            .setDisplayName(name)
                            .apply {
                                if (photoUrl.isNotEmpty()) {
                                    setPhotoUri(Uri.parse(photoUrl))
                                }
                            }
                            .build()
                        user?.updateProfile(profileUpdates)

                        user?.uid?.let { uid ->
                            saveUserDataToFirestore(uid, name, email, photoUrl)
                        }
                        showWelcomeMessageAndFinish(name)
                    }
                    .addOnFailureListener { createTaskException ->
                        showLoading(false)
                        Toast.makeText(this, "Firebase Auth Failed: ${createTaskException.localizedMessage}", Toast.LENGTH_LONG).show()
                        Log.e("AuthActivity", "Firebase Create User Failed", createTaskException)
                    }
            }
    }

    private fun saveUserDataToFirestore(uid: String, name: String, email: String, photoUrl: String = "") {
        val currentUser = auth.currentUser
        val userPhotoUrl = photoUrl.ifEmpty { currentUser?.photoUrl?.toString().orEmpty() }
        val userMap = mutableMapOf<String, Any>(
            "uid" to uid,
            "name" to name,
            "email" to email,
            "lastLogin" to System.currentTimeMillis()
        )
        if (userPhotoUrl.isNotEmpty()) {
            userMap["photoUrl"] = userPhotoUrl
        }
        firestore.collection("users").document(uid)
            .set(userMap, SetOptions.merge())
            .addOnCompleteListener {
                AnantFirebaseMessagingService.syncFcmTokenNow()
            }
    }

    private fun showLoading(isLoading: Boolean) {
        binding.progressBarAuth.visibility = if (isLoading) View.VISIBLE else View.GONE
        binding.btnGoogleSignIn.isEnabled = !isLoading
    }

    private fun showWelcomeMessageAndFinish(userName: String) {
        val user = auth.currentUser
        val uid = user?.uid ?: ""
        val userEmail = user?.email?.lowercase(Locale.getDefault()) ?: ""
        val isOwner = (userEmail == "anantgalleryogr@gmail.com")

        firestore.collection("system_config").document("app_status")
            .get()
            .addOnSuccessListener { doc ->
                val isMaintenance = parseToBoolean(doc?.get("maintenanceMode"))
                val minVersionCode = doc?.getSafeLong("minVersionCode")?.toInt() ?: BuildConfig.VERSION_CODE

                if (isMaintenance && !isOwner) {
                    showLoading(false)
                    auth.signOut()
                    Toast.makeText(this, "System Under Maintenance. Please check back shortly!", Toast.LENGTH_LONG).show()
                    return@addOnSuccessListener
                }

                if (minVersionCode > BuildConfig.VERSION_CODE) {
                    showLoading(false)
                    auth.signOut()
                    Toast.makeText(this, "App Update Required. Opening Play Store...", Toast.LENGTH_LONG).show()
                    PlayStoreUtils.openPlayStore(this)
                    return@addOnSuccessListener
                }

                firestore.collection("users").document(uid)
                    .get()
                    .addOnSuccessListener { userDoc ->
                        val isBlocked = userDoc?.getBoolean("isBlocked") ?: false
                        if (isBlocked) {
                            showLoading(false)
                            auth.signOut()
                            Toast.makeText(this, "Your account has been suspended by system administrator.", Toast.LENGTH_LONG).show()
                            return@addOnSuccessListener
                        }

                        showLoading(false)
                        Toast.makeText(this, "Welcome to Anant Gallery, $userName!", Toast.LENGTH_LONG).show()
                        val intent = Intent(this, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                        PrivacyShieldHelper.markInAppNavigation()
                        startActivity(intent)
                        finish()
                    }
                    .addOnFailureListener {
                        showLoading(false)
                        Toast.makeText(this, "Welcome to Anant Gallery, $userName!", Toast.LENGTH_LONG).show()
                        val intent = Intent(this, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                        PrivacyShieldHelper.markInAppNavigation()
                        startActivity(intent)
                        finish()
                    }
            }
            .addOnFailureListener {
                showLoading(false)
                Toast.makeText(this, "Welcome to Anant Gallery, $userName!", Toast.LENGTH_LONG).show()
                val intent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                PrivacyShieldHelper.markInAppNavigation()
                startActivity(intent)
                finish()
            }
    }

    private fun openPrivacyPolicy() {
        val url = "https://anant-gallery.vercel.app/privacy.html"
        try {
            PrivacyShieldHelper.markInAppNavigation()

            val primaryColor = MaterialColors.getColor(
                this,
                androidx.appcompat.R.attr.colorPrimary,
                Color.parseColor("#6750A4")
            )

            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(primaryColor)
                .build()

            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()

            customTabsIntent.launchUrl(this, Uri.parse(url))
        } catch (_: Exception) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Privacy Policy: $url", Toast.LENGTH_LONG).show()
            }
        }
    }
}
