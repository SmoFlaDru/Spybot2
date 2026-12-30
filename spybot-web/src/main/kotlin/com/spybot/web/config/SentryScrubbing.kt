package com.spybot.web.config

import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.protocol.SentryTransaction
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Keeps login codes (/link_auth) and the Steam API key, both query parameters, out of Sentry. */
@Configuration
class SentryScrubbing {
    @Bean
    fun sentryEventScrubber() =
        SentryOptions.BeforeSendCallback { event, _ ->
            scrub(event)
            event
        }

    @Bean
    fun sentryTransactionScrubber() =
        SentryOptions.BeforeSendTransactionCallback { transaction, _ ->
            scrub(transaction)
            transaction
        }

    companion object {
        private val SECRET_PARAMETER = Regex("(^|[?&])(code|key)=[^&#\\s\"']+")

        fun redact(text: String): String = SECRET_PARAMETER.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}=[redacted]" }

        fun scrub(event: SentryEvent) {
            event.request?.let { request ->
                request.url = request.url?.let(::redact)
                request.queryString = request.queryString?.let(::redact)
            }
            event.breadcrumbs?.forEach { breadcrumb ->
                breadcrumb.message = breadcrumb.message?.let(::redact)
                breadcrumb.data.entries.forEach { entry -> (entry.value as? String)?.let { entry.setValue(redact(it)) } }
            }
            event.message?.let { message ->
                message.formatted = message.formatted?.let(::redact)
                message.params = message.params?.map(::redact)
            }
        }

        fun scrub(transaction: SentryTransaction) {
            transaction.request?.let { request ->
                request.url = request.url?.let(::redact)
                request.queryString = request.queryString?.let(::redact)
            }
            transaction.contexts.trace
                ?.data
                ?.entries
                ?.forEach { entry -> (entry.value as? String)?.let { entry.setValue(redact(it)) } }
            transaction.spans.forEach { span ->
                span.data?.entries?.forEach { entry -> (entry.value as? String)?.let { entry.setValue(redact(it)) } }
            }
            // A span's description cannot be changed, so one that holds a secret is not sent at all.
            transaction.spans.removeIf { span -> span.description?.let { redact(it) != it } == true }
        }
    }
}
