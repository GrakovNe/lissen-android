package org.grakovne.lissen

import android.app.Application
import android.content.Context
import dagger.hilt.android.HiltAndroidApp
import org.acra.ACRA
import org.acra.ReportField
import org.acra.config.httpSender
import org.acra.config.toast
import org.acra.data.StringFormat
import org.acra.ktx.initAcra
import org.acra.security.TLS
import org.acra.sender.HttpSender
import org.grakovne.lissen.common.RunningComponent
import org.grakovne.lissen.logging.LissenLogProvider
import org.grakovne.lissen.persistence.preferences.DiagnosticsPreferences
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class LissenApplication : Application() {
  @Inject
  lateinit var runningComponents: Set<@JvmSuppressWildcards RunningComponent>

  @Inject
  lateinit var lissenLogProvider: LissenLogProvider

  @Inject
  lateinit var preferences: DiagnosticsPreferences

  override fun attachBaseContext(base: Context) {
    super.attachBaseContext(base)

    if (BuildConfig.DEBUG.not()) {
      initCrashReporting()
    }
  }

  override fun onCreate() {
    super.onCreate()
    appContext = applicationContext

    initLogging()
    initRunningComponents()
  }

  private fun initRunningComponents() {
    runningComponents.forEach {
      try {
        it.onCreate()
      } catch (ex: Exception) {
        Timber.e("Unable to register Running component due to: ${ex.message}")
      }
    }
  }

  private fun initLogging() {
    if (BuildConfig.DEBUG) {
      Timber.plant(Timber.DebugTree())
    }

    if (preferences.isActivityLoggingEnabled()) {
      try {
        Timber.plant(lissenLogProvider.provideLoggingTree())
      } catch (ex: Exception) {
        Timber.e("Unable to plant file logging tree due to: ${ex.message}")
      }
    }
  }

  private fun initCrashReporting() {
    initAcra {
      ACRA.DEV_LOGGING = true
      sharedPreferencesName = "secure_prefs"

      buildConfigClass = BuildConfig::class.java
      reportFormat = StringFormat.JSON

      httpSender {
        uri = "https://acrarium.grakovne.org/report"
        basicAuthLogin = "M44DCNA0c1ikg3PA"
        basicAuthPassword = "AbEG6y3mIwp5Yn9K"
        httpMethod = HttpSender.Method.POST
        dropReportsOnTimeout = false
        tlsProtocols = listOf(TLS.V1_3, TLS.V1_2)
      }

      toast {
        text = getString(R.string.app_crach_toast)
      }

      // Acrarium 2.0 rejects a report without REPORT_ID, USER_CRASH_DATE, INSTALLATION_ID or STACK_TRACE.
      reportContent =
        listOf(
          ReportField.REPORT_ID,
          ReportField.USER_CRASH_DATE,
          ReportField.INSTALLATION_ID,
          ReportField.APP_VERSION_NAME,
          ReportField.APP_VERSION_CODE,
          ReportField.ANDROID_VERSION,
          ReportField.PHONE_MODEL,
          ReportField.STACK_TRACE,
        )
    }
  }

  companion object {
    lateinit var appContext: Context
      private set
  }
}
