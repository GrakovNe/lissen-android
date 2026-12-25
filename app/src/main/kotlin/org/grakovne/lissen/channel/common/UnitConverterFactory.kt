package org.grakovne.lissen.channel.common

import okhttp3.ResponseBody
import retrofit2.Converter
import retrofit2.Retrofit
import java.lang.reflect.Type

/** Converts any response body for `Unit` endpoints to `Unit`, whatever the body holds. */
class UnitConverterFactory : Converter.Factory() {
  override fun responseBodyConverter(
    type: Type,
    annotations: Array<out Annotation>,
    retrofit: Retrofit,
  ): Converter<ResponseBody, *>? =
    if (getRawType(type) == Unit::class.java) {
      Converter<ResponseBody, Unit> {
        it.close()
        Unit
      }
    } else {
      null
    }
}
