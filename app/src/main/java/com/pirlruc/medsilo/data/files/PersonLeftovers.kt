package com.pirlruc.medsilo.data.files

import com.pirlruc.medsilo.domain.person.PersonRegistry

/** The one rule for what the startup sweeps may remove: files of a person who has no registry row and no key slot. */
object PersonLeftovers {
    /** True when [id] is not the owner, is not in [registered] (the rows of a registry that read cleanly) and has no key slot. */
    fun removable(id: String, registered: Set<String>, hasSlot: (String) -> Boolean): Boolean =
        id != PersonRegistry.DEFAULT_ID && id !in registered && !hasSlot(id)
}
