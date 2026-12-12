package com.pirlruc.medsilo.domain.person

/** How this install relates to what is on the phone. [OLD_INSTALL] and [KEYS_LOST] block the app; nothing is deleted or overwritten. */
enum class InstallState {
    /** Nothing on the phone: first-time setup. */
    FRESH,

    /** Set up, with the people registry slot present. */
    READY,

    /** Set up by 0.5.0 or earlier: the registry slot is absent. */
    OLD_INSTALL,

    /** Not set up, yet credentials, databases or attachments exist: the credentials file cannot be read. */
    KEYS_LOST,
    ;

    /** True when the app must show a fixed explanation instead of the lock screen. */
    val blocked: Boolean get() = this == OLD_INSTALL || this == KEYS_LOST

    companion object {
        /** [leftovers]: a `vault.*`, PIN, recovery or registry slot, a `medsilo*.db` file or an attachment `.bin` exists. */
        fun classify(provisioned: Boolean, hasPeopleSlot: Boolean, leftovers: Boolean): InstallState = when {
            provisioned && hasPeopleSlot -> READY
            provisioned -> OLD_INSTALL
            leftovers -> KEYS_LOST
            else -> FRESH
        }
    }
}
