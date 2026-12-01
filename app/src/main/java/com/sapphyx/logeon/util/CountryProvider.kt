package com.sapphyx.logeon.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

object CountryProvider {
    @Volatile
    private var cachedEntry: Pair<Locale, List<String>>? = null

    fun getCachedCountries(displayLocale: Locale = Locale.getDefault()): List<String>? {
        return cachedEntry?.takeIf { it.first == displayLocale }?.second
    }

    fun getSortedCountries(displayLocale: Locale = Locale.getDefault()): List<String> {
        getCachedCountries(displayLocale)?.let { return it }

        val computed = Locale.getISOCountries()
            .map { code ->
                Locale.Builder()
                    .setRegion(code)
                    .build()
                    .getDisplayCountry(displayLocale)
            }
            .filter { it.isNotBlank() }
            .distinct()
            .sortedWith(Collator.getInstance(displayLocale))

        cachedEntry = displayLocale to computed
        return computed
    }

    suspend fun getSortedCountriesAsync(
        displayLocale: Locale = Locale.getDefault(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default
    ): List<String> {
        getCachedCountries(displayLocale)?.let { return it }
        return withContext(dispatcher) {
            getSortedCountries(displayLocale)
        }
    }

    internal fun clearCache() {
        cachedEntry = null
    }
}