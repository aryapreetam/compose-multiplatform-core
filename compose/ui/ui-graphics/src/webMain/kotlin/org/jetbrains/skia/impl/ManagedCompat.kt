/*
 * Copyright 2026 Project Luta
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jetbrains.skia.impl

/**
 * Pure-Kotlin web compatibility base types matching Skiko's `org.jetbrains.skia.impl`
 * lifecycle hierarchy (`Native`, `Managed`, `RefCnt`, and `Managed.use`) with zero `skiko.wasm`.
 */
abstract class Native

abstract class Managed : Native(), AutoCloseable {
    private var _closed: Boolean = false

    open val isClosed: Boolean
        get() = _closed

    override fun close() {
        _closed = true
    }
}

abstract class RefCnt : Managed() {
    val refCount: Int
        get() = if (isClosed) 0 else 1
}

inline fun <T : Managed, R> T.use(block: (T) -> R): R {
    try {
        return block(this)
    } finally {
        close()
    }
}
