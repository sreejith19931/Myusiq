package com.music.myusiq.utils

enum class InstallOutcome(val retryable: Boolean, val failure: UpdateFailure?) {
    SUCCESS(false, null),
    NETWORK_ERROR(true, UpdateFailure.NETWORK),
    SIZE_MISMATCH(false, UpdateFailure.SIZE_MISMATCH),
    HASH_MISMATCH(false, UpdateFailure.HASH_MISMATCH),
    BAD_SOURCE(false, UpdateFailure.BAD_SOURCE),
    INSTALL_ERROR(false, UpdateFailure.INSTALLER),
}
