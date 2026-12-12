package tracing

import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.util.MethodNameFormatter
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class ResultSpanNameSpec {

    @Test
    fun `formatter strips Kotlin Result mangling from method names`() {
        val methodNames = ResultSpanService::class.java.declaredMethods.map { it.name }.toSet()
        val customMethodNames = CustomResultSpanService::class.java.declaredMethods.map { it.name }.toSet()
        val defaultMethod = methodNames.single { it.startsWith("defaultSpan-") }
        val customMethod = customMethodNames.single { it.startsWith("customSpan-") }
        val backtickMethod = methodNames.single { it == "hyphen-name" }
        val longBacktickMethod = methodNames.single { it == "long-hyphenated-backtick-name" }

        Assertions.assertNotEquals("defaultSpan", defaultMethod)
        Assertions.assertNotEquals("customSpan", customMethod)
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format(defaultMethod))
        Assertions.assertEquals("customSpan", MethodNameFormatter.format(customMethod))
        Assertions.assertEquals("customSpan#helloworld", MethodNameFormatter.format(customMethod) + "#helloworld")
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format("defaultSpan-abcdefg"))
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format("defaultSpan-abcdefg\$default"))
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format("defaultSpan-abc-efg\$default"))
        Assertions.assertEquals("defaultSpan-longerHash", MethodNameFormatter.format("defaultSpan-longerHash"))
        Assertions.assertEquals("defaultSpan-", MethodNameFormatter.format("defaultSpan-"))
        Assertions.assertEquals("defaultSpan-\$default", MethodNameFormatter.format("defaultSpan-\$default"))
        Assertions.assertEquals("defaultSpan-short", MethodNameFormatter.format("defaultSpan-short"))
        Assertions.assertEquals("defaultSpan-hash\$other", MethodNameFormatter.format("defaultSpan-hash\$other"))
        Assertions.assertEquals("plainMethod", MethodNameFormatter.format("plainMethod"))
        Assertions.assertEquals("hyphen-name", MethodNameFormatter.format(backtickMethod))
        Assertions.assertEquals("long-hyphenated-backtick-name", MethodNameFormatter.format(longBacktickMethod))
    }

    @Test
    fun `formatter keeps backtick names that look mangled when the declaring type is known`() {
        val type = ResultSpanService::class.java
        val methodNames = type.declaredMethods.map { it.name }.toSet()
        val defaultMethod = methodNames.single { it.startsWith("defaultSpan-") }
        val mangledRefresh = methodNames.single { it.startsWith("refresh-") && it != "refresh-billing" }

        Assertions.assertTrue(methodNames.contains("refresh-billing"))
        Assertions.assertEquals("refresh", MethodNameFormatter.format(type, mangledRefresh))
        Assertions.assertEquals("refresh-billing", MethodNameFormatter.format(type, "refresh-billing"))
        Assertions.assertEquals("refresh", MethodNameFormatter.format(type, "refresh"))
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format(type, defaultMethod))
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format(type, defaultMethod + "\$default"))
        Assertions.assertEquals("hyphen-name", MethodNameFormatter.format(type, "hyphen-name"))
        Assertions.assertEquals("defaultSpan", MethodNameFormatter.format(ResultSpanSubService::class.java, defaultMethod))
        Assertions.assertEquals("refresh-billing", MethodNameFormatter.format(ResultSpanSubService::class.java, "refresh-billing"))
    }
}

open class ResultSpanService {

    @NewSpan
    open fun defaultSpan(): Result<String> = Result.success("hello")

    open fun `hyphen-name`(): String = "hello"

    open fun `long-hyphenated-backtick-name`(): String = "hello"

    open fun refresh(): String = "hello"

    open fun refresh(id: BillingId): String = id.value

    open fun `refresh-billing`(): String = "hello"
}

open class CustomResultSpanService {

    @NewSpan("helloworld")
    open fun customSpan(): Result<String> = Result.success("hello")
}

open class ResultSpanSubService : ResultSpanService()

@JvmInline
value class BillingId(val value: String)
