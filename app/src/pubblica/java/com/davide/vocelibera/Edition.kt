package com.davide.vocelibera

/**
 * Edizione compilata (flavor pubblica).
 * La pubblica non attiva Strumenti; la personale lo attiva e disattiva
 * l'OTA GitHub, pur mantenendo stessa package/firma per aggiornare sopra
 * la pubblica senza perdere libreria e modelli.
 */
object Edition {
    const val PERSONAL: Boolean = false
    const val NAME: String = "pubblica"
}
