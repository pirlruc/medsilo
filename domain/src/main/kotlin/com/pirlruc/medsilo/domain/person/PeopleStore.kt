package com.pirlruc.medsilo.domain.person

import com.pirlruc.medsilo.domain.lock.SlotStore
import com.pirlruc.medsilo.domain.lock.Slots
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** What the registry slot holds. */
sealed interface PeopleState {
    /** The slot decoded; [rows] are the people besides the owner. */
    class Ready(val rows: List<PersonRecord>) : PeopleState

    /** The slot is absent. Never read as "no people": the app is not set up, or it is an install of 0.5.0 or earlier. */
    data object Missing : PeopleState

    /** The slot is present but does not decrypt or decode. */
    data object Unreadable : PeopleState
}

/** Reads and changes the registry slot. Callers that add a person write it through the keyring, in one commit with the key. */
class PeopleStore(private val store: SlotStore) {
    /** The registry as it is on disk right now. */
    fun read(): PeopleState {
        if (!store.present(Slots.PEOPLE)) return PeopleState.Missing
        val bytes = store.read(Slots.PEOPLE) ?: return PeopleState.Unreadable
        val text = utf8(bytes) ?: return PeopleState.Unreadable
        return PeopleCodec.decode(text)?.let { PeopleState.Ready(it) } ?: PeopleState.Unreadable
    }

    /** Ids of every non-owner key slot, sorted, whether or not the registry can be read. Decrypts nothing. */
    fun keyedIds(): List<String> = store.names().filter { it.startsWith(VAULT_PREFIX) }
        .map { it.removePrefix(VAULT_PREFIX) }.filter { it != PersonRegistry.DEFAULT_ID }.sorted()

    /** Drop [id]'s row. True when the row is gone afterwards, also when it already was. False for the owner or an unwritable registry. */
    fun remove(id: String): Boolean {
        val state = read() as? PeopleState.Ready
        val text = state?.takeIf { id != PersonRegistry.DEFAULT_ID }?.let { PeopleCodec.encode(it.rows.filter { row -> row.id != id }) }
        return when {
            state == null || text == null -> false
            state.rows.none { it.id == id } -> true
            else -> store.commit(mapOf(Slots.PEOPLE to text.toByteArray(Charsets.UTF_8)))
        }
    }

    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private companion object {
        const val VAULT_PREFIX = "vault."
    }
}
