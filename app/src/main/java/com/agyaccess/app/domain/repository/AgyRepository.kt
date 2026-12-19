package com.agyaccess.app.domain.repository

import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.ServerStatus
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import kotlinx.coroutines.flow.StateFlow

/**
 * Contrat du dépôt gérant les sessions concurrentes et la télémétrie PC de l'agent agy.
 */
interface AgyRepository {

    /**
     * Flux réactif de toutes les sessions connues et de leur état d'exécution
     * temps réel (messages, streaming en cours, statuts d'outils, reconnexion).
     */
    val sessionsRuntime: StateFlow<Map<String, SessionRuntimeState>>

    /** Vérifie la joignabilité du bridge et mesure la latence réseau. */
    suspend fun checkHealth(): Result<ServerHealthState.Online>

    /** Récupère la télémétrie PC complète (modèle actif, modèles disponibles, quotas 5h/7j). */
    suspend fun fetchServerStatus(): Result<ServerStatus>

    /** Récupère et synchronise la liste des sessions actives/archivées depuis le serveur. */
    suspend fun refreshSessions(): Result<List<Session>>

    /** Charge l'historique complet (messages, outils, usage) d'une session depuis le serveur. */
    suspend fun loadSessionDetail(sessionId: String): Result<SessionRuntimeState>

    /** Crée une nouvelle session distante et initialise son état local. */
    suspend fun createSession(title: String? = null): Result<Session>

    /** Renomme une session sur le serveur et localement. */
    suspend fun renameSession(sessionId: String, title: String): Result<Session>

    /**
     * Envoie un prompt validé sur [sessionId] et lance (ou réutilise) son flux SSE
     * en tâche de fond sans bloquer les autres sessions.
     */
    suspend fun sendPrompt(
        sessionId: String,
        prompt: String,
        mode: String = "auto",
        modelOverride: String? = null
    ): Result<Unit>

    /** Attache l'écoute SSE sur une session déjà en cours d'exécution ou persistante. */
    fun attachStreamIfRunning(sessionId: String)

    /** Force la vérification et reconnexion des flux actifs (ex: retour au premier plan). */
    fun reconnectActiveStreams()

    /** Interrompt la tâche en cours sur le serveur et stoppe le flux SSE local. */
    suspend fun cancelSession(sessionId: String): Result<Unit>

    /** Marque une session comme consultée (efface le badge de mise à jour en arrière-plan). */
    fun markSessionRead(sessionId: String)

    /** Indique quelle session est actuellement affichée à l'écran (gestion des badges non-lus). */
    fun setViewedSession(sessionId: String?)

    /** Archive ou désarchive localement une session dans le tiroir. */
    fun toggleArchiveLocal(sessionId: String)

    /** Supprime définitivement une session du serveur et de l'état local. */
    suspend fun deleteSession(sessionId: String): Result<Unit>
}
