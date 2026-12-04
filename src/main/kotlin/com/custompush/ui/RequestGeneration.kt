package com.custompush.ui

/** Monotonic token helper for discarding stale background results. */
class RequestGeneration {
    private var value: Int = 0

    fun next(): Int = ++value

    fun isCurrent(token: Int): Boolean = token == value
}
