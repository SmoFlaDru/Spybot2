package com.spybot.web.config

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.ConversionService
import org.springframework.core.convert.TypeDescriptor
import org.springframework.core.convert.converter.Converter
import org.springframework.core.convert.converter.GenericConverter
import org.springframework.core.convert.support.GenericConversionService
import org.springframework.core.serializer.support.DeserializingConverter
import org.springframework.core.serializer.support.SerializingConverter

@Configuration
class SessionConfig {
    /**
     * How Spring Session turns session attributes into bytes and back. A stored attribute that no
     * longer deserializes (a dependency update changed a class) is read as absent, so its owner has
     * to log in again instead of getting an error on every request.
     */
    @Bean("springSessionConversionService")
    fun springSessionConversionService(): ConversionService {
        val log = LoggerFactory.getLogger(javaClass)
        val serialize = SerializingConverter()
        val deserialize = DeserializingConverter(javaClass.classLoader)
        return GenericConversionService().apply {
            addConverter(Any::class.java, ByteArray::class.java, Converter<Any, ByteArray> { serialize.convert(it) })
            addConverter(
                object : GenericConverter {
                    override fun getConvertibleTypes() = setOf(GenericConverter.ConvertiblePair(ByteArray::class.java, Any::class.java))

                    override fun convert(
                        source: Any?,
                        sourceType: TypeDescriptor,
                        targetType: TypeDescriptor,
                    ): Any? =
                        try {
                            deserialize.convert(source as ByteArray)
                        } catch (e: RuntimeException) {
                            log.warn("Dropping a session attribute that can no longer be read", e)
                            null
                        }
                },
            )
        }
    }
}
