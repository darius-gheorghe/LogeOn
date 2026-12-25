package com.sapphyx.logeon.data.model

import java.util.Calendar
import java.util.TimeZone

data class UserProfile(
    val uid: String = "",
    val email: String = "",
    val username: String = "",
    val displayName: String? = null,
    val bio: String? = null,
    val dateOfBirthMillis: Long = 0L,
    val country: String = "",
    val onboardingCompleted: Boolean = false,
    val photoUrl: String? = null,
    val followerCount: Long = 0L,
    val followingCount: Long = 0L,
    val totalViews: Long = 0L,
) {

    fun calculateAge(nowMillis: Long = System.currentTimeMillis()): Int? {
        val millis = dateOfBirthMillis.takeIf { it > 0L } ?: return null
        val utc = TimeZone.getTimeZone(TIMEZONE_ID)
        val birthCal = Calendar.getInstance(utc).apply { timeInMillis = millis }
        val nowCal = Calendar.getInstance(utc).apply { timeInMillis = nowMillis }
        var years = nowCal.get(Calendar.YEAR) - birthCal.get(Calendar.YEAR)
        val nowMonth = nowCal.get(Calendar.MONTH)
        val birthMonth = birthCal.get(Calendar.MONTH)
        if (nowMonth < birthMonth ||
            (nowMonth == birthMonth && nowCal.get(Calendar.DAY_OF_MONTH) < birthCal.get(Calendar.DAY_OF_MONTH))
        ) {
            years--
        }
        return years.coerceAtLeast(0)
    }

    private companion object {
        const val TIMEZONE_ID = "UTC"
    }
}