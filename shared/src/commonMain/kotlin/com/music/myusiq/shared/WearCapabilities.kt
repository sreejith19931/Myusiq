package com.music.myusiq.shared

/**
 * Capability names for the Wear OS Data Layer.
 *
 * The watch asks CapabilityClient for [PHONE_APP]; the phone advertises it in
 * app/src/main/res/values/wear.xml. Both sides must use this one string, which
 * a unit test checks.
 */
object WearCapabilities {
    const val PHONE_APP = "myusiq_phone_app"
    const val WEAR_APP = "myusiq_wear_app"
}
