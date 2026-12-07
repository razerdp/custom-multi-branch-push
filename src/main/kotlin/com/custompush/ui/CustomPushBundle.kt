package com.custompush.ui

import com.intellij.DynamicBundle

/**
 * Localized strings for the MR target/upstream reminder.
 *
 * The bundle is registered in plugin.xml so the IDE locale selects
 * `CustomPushBundle.properties` (English) or `CustomPushBundle_zh.properties`
 * (Chinese).
 */
class CustomPushBundle private constructor() : DynamicBundle(CustomPushBundle::class.java, BUNDLE) {

    companion object {
        private const val BUNDLE = "messages.CustomPushBundle"
        private val INSTANCE = CustomPushBundle()

        fun message(key: String, vararg params: Any): String = INSTANCE.getMessage(key, *params)
    }
}
