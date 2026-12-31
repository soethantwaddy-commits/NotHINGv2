package com.nothing.meshlink.core.common

sealed interface OperationResult<out T> {
    data class Success<T>(val value: T) : OperationResult<T>
    data class Failure(val reason: String, val cause: Throwable? = null) : OperationResult<Nothing>
}
