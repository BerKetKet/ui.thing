package rx.beta.blocker.autofill

/**
 * Phase 6D (D28): the keys of the client-state bundle the fill response carries to
 * `onSaveRequest`. Small, and NEVER a secret: only the target identity (package,
 * web domain, scheme — all of which the target app's own screen already shows) plus
 * the app label for the entry title. No username, no password, no title, no URL
 * beyond the domain the browser itself reported.
 */
object ClientStateKeys {
    const val PACKAGE = "package"
    const val WEB_DOMAIN = "web_domain"
    const val WEB_SCHEME = "web_scheme"
}
