package com.nothing.meshlink.core.security

object SecurityPolicy {
    const val MAX_PASSPHRASE_LENGTH = 256
    const val PBKDF2_ITERATIONS = 150_000
    const val AES_GCM_TAG_BITS = 128
}
