package rx.beta.blocker.koofr

/**
 * The single Koofr account Digitalis talks to (decision D13).
 *
 * Single user, one account, no switching: the login email lives here and only here, so a public repo
 * exposes no other personal data. The login panel asks for the app password alone; this constant
 * supplies the Basic-auth user name.
 */
object KoofrAccount {
    const val EMAIL = "berketket@protonmail.com"
}
