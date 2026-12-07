package com.example.gpstracker.ui.model

/** Who is using the app. [Guest] is the no-account demo mode. */
sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data object Guest : SessionState
    data class SignedIn(val name: String, val email: String) : SessionState
}

/** Field errors for the vehicle form; null means the field is valid. */
data class VehicleErrorsUi(
    val consumption: String? = null,
    val price: String? = null,
    val monthlyKm: String? = null,
)
