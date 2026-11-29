package com.monkopedia.awakener.wm

import com.monkopedia.awakener.registry.AgentId
import com.monkopedia.awakener.registry.BusOutcome
import com.monkopedia.awakener.registry.SurfaceDescriptor
import kotlinx.coroutines.flow.Flow

/** A window that can have an agent bound to it. Docks are excluded by construction. */
data class Surface(
    val id: SurfaceId,
    val appId: String?,
    val title: String?,
    val pid: Int?,
    /**
     * Whether the compositor considers this the surface the user is working in.
     *
     * Here because the hotkey has no other way to say "this window". A binding invoked from a
     * key press names no surface at all — the user's answer to "which one" is where their focus
     * already is — so without this the entry point would need either an argument the hotkey
     * cannot supply or a fourth compositor call to ask. It is a fact about the snapshot rather
     * than a durable one, which is why it is deliberately absent from [descriptor]: two windows
     * of one app are the same surface whichever of them is focused right now.
     *
     * Defaulted so that every existing construction site keeps compiling and, more to the point,
     * so that an implementation with no notion of focus reports the honest answer rather than
     * having to invent one.
     */
    val focused: Boolean = false,
) {
    /**
     * The compositor-agnostic facts `:registry` keys a durable binding on.
     *
     * [id] is deliberately absent: sway mints a fresh `con_id` every time a window maps, so a
     * binding keyed on it would be forgotten at the next login — which is the exact failure the
     * registry exists to prevent.
     */
    val descriptor: SurfaceDescriptor get() = SurfaceDescriptor(appId, title, pid)
}

/**
 * A live compositor handle. Valid only for as long as the window is mapped; anything that has
 * to survive a restart uses `SurfaceKey` instead.
 */
@JvmInline
value class SurfaceId(val raw: Long)

/** How to bring a dock into being for a surface. */
data class DockSpec(
    /**
     * The `app_id` the dock window will report, or under
     * [DockIdentity.PER_SURFACE_APP_ID] the prefix it is derived from. It must be predictable
     * *before* the window exists, because sway matches focus rules at map time — this is what
     * makes [WmFlags.dockFocusOnMap] expressible at all.
     *
     * It is emphatically *not* an identifier: every dock is the same panel program, so all of
     * them report the same `app_id` unless [WmFlags.dockIdentity] says otherwise.
     */
    val appId: String,
    /**
     * Command sway runs to produce the dock window. Any occurrence of [APP_ID_PLACEHOLDER] is
     * replaced with the `app_id` this dock is expected to report, which is how a dock program
     * gets told the per-surface name under [DockIdentity.PER_SURFACE_APP_ID].
     */
    val command: String,
) {
    companion object {
        const val APP_ID_PLACEHOLDER = "{app_id}"
    }
}

sealed interface SurfaceChange {
    val id: SurfaceId

    data class Appeared(override val id: SurfaceId, val surface: Surface) : SurfaceChange
    data class Vanished(override val id: SurfaceId) : SurfaceChange
    data class Focused(override val id: SurfaceId) : SurfaceChange

    /**
     * The window's title changed, and [title] is what it is now.
     *
     * Compositor-agnostic in the way the other three are: a title is a fact about a window, not a
     * sway concept, and nothing here says how the change was noticed. It is separate from
     * [Appeared] because it is the *only* change that carries a fresh value for something a
     * caller may already be displaying — the tab of a woken surface is named from it (#177) — and
     * folding it into [Appeared] would tell a collector a window it already knows about had just
     * been created.
     *
     * [title] is null where the window has none, which is an honest absence rather than an empty
     * string: a window that dropped its title and one that set it to `""` are different things,
     * and only the second is a title.
     *
     * **These bytes are the window's own.** Whatever runs in the window picks them — any web page
     * sets `document.title` — so a consumer that puts this anywhere with a syntax owes that
     * syntax an escaping. `:connector` calls this class of fact `Trust.WINDOW` and refuses it by
     * default; `TabTitle` is the escaping for the one consumer inside this module.
     */
    data class Retitled(override val id: SurfaceId, val title: String?) : SurfaceChange
}

/**
 * The compositor session behind [WindowManager.changes] ended: the connection the stream was
 * riding on died rather than being closed by the collector.
 *
 * It exists because the two are otherwise the same observation — a stream that stops producing —
 * and they want opposite responses. Nothing happening is the desktop's normal resting state; the
 * compositor going away means every handle, every dock and the whole in-memory view of the tree
 * describes a session that no longer exists. A collector that cannot tell them apart treats the
 * second as the first and keeps waiting, which is what this is here to prevent.
 *
 * Deliberately compositor-agnostic: a collector learns that the session ended, not what was
 * speaking on the other end of the socket.
 */
class CompositorSessionEnded(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * A live dock bound to a surface.
 *
 * Teardown lives here rather than as a `detach` on [WindowManager] deliberately: the design's
 * working agreement holds the interface to three calls, and a handle returned by `attach` is
 * the natural owner of its own lifetime. It is not optional politeness — sway leaves both the
 * dock and its split container standing when a surface dies, so something must close this.
 *
 * **Visibility lives here for the same reason, and that placement is a decision rather than a
 * convenience.** [hide] and [show] are two more verbs, and the working agreement in
 * `docs/design.md` holds [WindowManager] itself to three calls — so they go on the handle, which
 * is already the owner of one dock's lifetime and is not covered by that agreement. What is
 * genuinely new is that a *fresh process* has to find an existing dock before it can hide one, and
 * no handle survives a one-shot `awakener-invoke`. That lookup is deliberately **not** a fourth
 * call on [WindowManager] either: it is `SwayWindowManager.dockFor`, a concrete method the
 * composition root passes down as a lambda, exactly as `reapOrphans` already is. See #94, which is
 * where the size of that interface is being settled; this is input to it, not a decision taken on
 * its behalf.
 *
 * Every method here is covered by [WindowManager]'s concurrency contract.
 */
interface DockHandle : AutoCloseable {
    val surface: SurfaceId
    val agent: AgentId
    val dockId: SurfaceId

    /** Raises the dock and focuses it, for a hotkey invocation on an already-bound surface. */
    suspend fun focus()

    /** Applies the resting-focus rule, so a later tab switch lands where the flag says. */
    suspend fun settleFocus()

    /**
     * Whether the dock is out of the layout right now — hidden rather than torn down.
     *
     * A read, not an edit: it answers from the compositor's current tree, so a dock a *user* took
     * out or put back by hand reads exactly the same as one [hide] and [show] moved. That is
     * deliberate. awakener holds no "is it hidden" bit of its own, because a bit would be the one
     * thing a hand on the compositor could make wrong, and the hotkey's whole job is to do the
     * opposite of whatever the window is doing now.
     */
    suspend fun hidden(): Boolean

    /**
     * Takes the dock out of the layout while leaving its process running, and returns whether
     * this call is what did it.
     *
     * The distinction from [detach] is the entire point and is not stylistic: the dock is a
     * terminal with a live agent session in it, so tearing it down destroys the accumulated
     * context this project exists to keep. Hiding costs the window and nothing else — the process
     * keeps running, its scrollback survives, and [show] brings it back where it was.
     *
     * Idempotent: hiding a dock that is already hidden is a no-op that returns false, so a caller
     * racing another press cannot double-hide anything.
     */
    suspend fun hide(): Boolean

    /**
     * Puts a hidden dock back beside its surface, and returns whether this call is what did it.
     *
     * Restoring is not the inverse command of hiding — the geometry does not survive the trip, so
     * an implementation owes the caller the dock's configured position and size back, not merely
     * a window on screen again.
     *
     * Idempotent in the same way [hide] is: showing a dock that is already standing returns false
     * and touches nothing.
     */
    suspend fun show(): Boolean

    /** Tears the dock down and, per flags, normalises the container it leaves behind. */
    suspend fun detach()

    override fun close() {
        // AutoCloseable for try-with-resources at call sites that cannot suspend; the real
        // work is in detach(). Implementations override this to bridge.
    }
}

/**
 * A residue disposal a detach asked for and did not get.
 *
 * `BindingStore.unbind` returns a `Forget` whose `residue` half is reported rather than assumed,
 * precisely so a disposal that failed while the binding really did go can be told from one that
 * succeeded. `SwayDockHandle.detach` dropped that value on the floor (#115), so the same failure
 * was loud through `awakener-registry forget` — which exits 3 for it — and silent through the
 * window manager, on the path a user never invokes deliberately: closing a dock takes it
 * automatically.
 *
 * Named after what it is *about* rather than after the detach it happened during, because the
 * thing still on disk is what a reader has to act on. [path] is where the residue still is, and
 * [reason] is the store's own account of why it is still there.
 *
 * **Every field is reachable from a test and from [toString].** That is not tidiness: review of
 * #115 mutated [surface] to [dock] and the whole `:wm` suite stayed green, because nothing
 * asserted on it and nothing printed it — a field carried with confidence that no observation
 * could contradict, which is the exact defect family this class exists to remove. [surface] is
 * kept rather than dropped because it is the only field naming a **live compositor window**:
 * [key] is the durable identity that outlives the window, and [dock] is a panel that is already
 * gone by the time this record exists, so a reader who wants to look at the window whose model
 * is still on disk has nothing else to go on.
 */
data class ResidueDisposalFailure(
    /** The surface whose binding was forgotten. */
    val surface: SurfaceId,
    /** The dock whose teardown asked for the forget. */
    val dock: SurfaceId,
    /** The durable key the residue belongs to, in its canonical form. */
    val key: String,
    /** Where the residue still is. */
    val path: String,
    /** Why it is still there, as the store reported it. */
    val reason: String,
) {
    /** One line, for a caller with a `println` and no interest in the parts. */
    override fun toString(): String =
        "the binding for $key was forgotten when dock ${dock.raw} beside surface ${surface.raw} " +
            "came down, but its residue is STILL AT $path — disposal failed: $reason"
}

/**
 * A floating detach's settle watch (#253) that failed once the detach itself had finished — sway
 * refusing a correction, or the tree unreadable — recorded instead of failing the detach (#258).
 */
data class SettleFailure(
    /** The surface the watch was restoring. */
    val surface: SurfaceId,
    /** The dock whose detach started the watch. */
    val dock: SurfaceId,
    /** Why the watch stopped. */
    val reason: String,
) {
    override fun toString(): String =
        "dock ${dock.raw} came down, but the settle of surface ${surface.raw} failed: $reason"
}

/**
 * A bus entry a detach's forget left on spanreed's roster — [BusOutcome.StillLive] or
 * [BusOutcome.Failed] — recorded beside [ResidueDisposalFailure] for the same reason (#188): the
 * binding is gone, so no later forget can reach the entry, and this path is the one nobody runs
 * deliberately.
 */
data class BusEntryLeft(
    /** The surface whose binding was forgotten. */
    val surface: SurfaceId,
    /** The dock whose teardown asked for the forget. */
    val dock: SurfaceId,
    /** The durable key the binding was under, in its canonical form. */
    val key: String,
    /** What the store reported about the entry. */
    val outcome: BusOutcome,
) {
    override fun toString(): String =
        "the binding for $key was forgotten when dock ${dock.raw} beside surface ${surface.raw} " +
            "came down, but its bus entry was left: $outcome"
}

/**
 * The compositor-agnostic binding interface.
 *
 * Deliberately tiny — `resolve`, `attach`, and change notification. Nothing above this may
 * learn which compositor is in use. [surfaces] is enumeration rather than a fourth behaviour:
 * it is how a caller obtains a [SurfaceId] to resolve in the first place.
 *
 * **Every call here, and every call on the [DockHandle]s it hands out, is safe to make
 * concurrently.** Two hotkeys pressed at once are an ordinary case — one on a Drab, which
 * attaches, and one on a bound surface, which focuses that surface's dock — and closing a handle
 * already tears its dock down from whatever coroutine happens to run it. None of these is a
 * single compositor operation, so an implementation owes callers whatever serialisation that
 * takes: one hotkey landing in the middle of another must not be able to stand a dock up in
 * somebody else's tab.
 */
interface WindowManager {
    suspend fun surfaces(): List<Surface>

    /**
     * The agent bound to [surface], or null if this is a Drab.
     *
     * Answered from the durable registry, so it resolves the same way after a reboot as it did
     * before one — a window is looked up by what outlives it, not by its compositor handle.
     */
    suspend fun resolve(surface: SurfaceId): AgentId?

    /**
     * Stands a dock up beside [surface] and records the binding it is standing for.
     *
     * @param agent the agent to bind, or null — the hotkey case — to use whatever this surface
     * is already bound to, minting a Lifeless if it is still a Drab.
     * @return a handle whose [DockHandle.agent] is the agent actually bound, which under
     * `registry.binding.rebind_policy=KEEP` is **not** necessarily the one passed in: a caller
     * holding a stale agent must not be able to strand the residue accumulated under the
     * existing one.
     */
    suspend fun attach(surface: SurfaceId, dock: DockSpec, agent: AgentId? = null): DockHandle

    /**
     * Every window change the compositor reports, for as long as it is there to report them.
     *
     * **The stream says when it is over, and why.** It completes normally when there is nothing
     * more to say — the collector stopped, or events are switched off — and fails with
     * [CompositorSessionEnded] when the session it was reading from died. Going quiet is not one
     * of the endings: an idle desktop is a live stream with nothing on it, which is the normal
     * resting state and must stay distinguishable from a compositor that is gone.
     */
    val changes: Flow<SurfaceChange>
}
