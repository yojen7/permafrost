package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.core.run.Dispatcher
import com.gorunjinian.metrovault.core.run.Job
import com.gorunjinian.metrovault.core.run.Scope
import com.gorunjinian.metrovault.core.run.withContext
import com.gorunjinian.metrovault.core.storage.Sessions

/**
 * What closes the session gate: [onEnd] runs on [main] once at the start, and again after a session
 * ends, however it ends (a pause, a lock button, a wipe, a session replaced). Posted to [main], never
 * run inside the call that ended the session. Ends that come close together may be seen as one.
 *
 * It follows [Sessions.ended], not whether a session is open: a session that ends and another that
 * opens before [onEnd] runs would leave a session open throughout, and the end of the first unseen.
 */
fun followSessionEnds(scope: Scope, main: Dispatcher, sessions: Sessions, onEnd: () -> Unit): Job =
    scope.launch { withContext(main) { sessions.ended.collect { onEnd() } } }
