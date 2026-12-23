package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class GeocodingResponse(
    @Json(name = "results") val results: List<GeocodingResult>? = null
)

@JsonClass(generateAdapter = true)
data class GeocodingResult(
    @Json(name = "name") val name: String,
    @Json(name = "latitude") val latitude: Double,
    @Json(name = "longitude") val longitude: Double,
    @Json(name = "country") val country: String? = null,
    @Json(name = "admin1") val admin1: String? = null
)

@JsonClass(generateAdapter = true)
data class WeatherApiResponse(
    @Json(name = "current") val current: CurrentWeather? = null
)

@JsonClass(generateAdapter = true)
data class CurrentWeather(
    @Json(name = "temperature_2m") val temperature: Double? = null,
    @Json(name = "relative_humidity_2m") val humidity: Int? = null,
    @Json(name = "weather_code") val weatherCode: Int? = null,
    @Json(name = "wind_speed_10m") val windSpeed: Double? = null
)

class WeatherService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    fun buildGeocodingUrl(cityName: String): String {
        val encoded = URLEncoder.encode(cityName.trim(), "UTF-8")
        return "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
    }

    suspend fun fetchWeather(cityName: String): String = withContext(Dispatchers.IO) {
        try {
            val cleanCity = cityName.trim().ifBlank { "New York" }
            val geoReq = Request.Builder().url(buildGeocodingUrl(cleanCity)).build()

            val firstResult = client.newCall(geoReq).execute().use { geoResp ->
                if (!geoResp.isSuccessful) return@withContext "Unable to find location for $cleanCity."
                val geoBody = geoResp.body?.string() ?: return@withContext "No location data received."
                val geoAdapter = moshi.adapter(GeocodingResponse::class.java)
                geoAdapter.fromJson(geoBody)?.results?.firstOrNull()
            } ?: return@withContext "Could not find a location matching $cleanCity."

            val weatherUrl = "https://api.open-meteo.com/v1/forecast?latitude=${firstResult.latitude}&longitude=${firstResult.longitude}&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m"
            val weatherReq = Request.Builder().url(weatherUrl).build()

            val cur = client.newCall(weatherReq).execute().use { weatherResp ->
                if (!weatherResp.isSuccessful) return@withContext "Unable to fetch current weather for ${firstResult.name}."
                val weatherBody = weatherResp.body?.string() ?: return@withContext "No weather data received."
                val weatherAdapter = moshi.adapter(WeatherApiResponse::class.java)
                weatherAdapter.fromJson(weatherBody)?.current
            } ?: return@withContext "Weather data unavailable."

            val desc = getWeatherDescription(cur.weatherCode ?: 0)
            val region = listOfNotNull(firstResult.name, firstResult.country).joinToString(", ")

            "The weather in $region is currently $desc with a temperature of ${cur.temperature}°C, humidity at ${cur.humidity}%, and wind speed of ${cur.windSpeed} km/h. (Source: Open-Meteo)"
        } catch (e: Exception) {
            "Error checking weather: ${e.localizedMessage ?: "Network error"}"
        }
    }

    private fun getWeatherDescription(code: Int): String {
        return when (code) {
            0 -> "Clear sky"
            1, 2 -> "Partly cloudy"
            3 -> "Overcast"
            45, 48 -> "Foggy"
            51, 53, 55 -> "Drizzle"
            61, 63, 65 -> "Rainy"
            71, 73, 75 -> "Snowy"
            80, 81, 82 -> "Rain showers"
            95, 96, 99 -> "Thunderstorms"
            else -> "Cloudy with variable conditions"
        }
    }
}
