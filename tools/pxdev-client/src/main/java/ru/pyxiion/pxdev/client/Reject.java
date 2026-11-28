package ru.pyxiion.pxdev.client;

/** A request failure that maps to the wire contract's {ok:false,status,error} reply. */
final class Reject extends RuntimeException {
    final String status;

    Reject(String status, String message) {
        super(message);
        this.status = status;
    }

    static Reject rejected(String message) {
        return new Reject("rejected", message);
    }

    static Reject unknown(String message) {
        return new Reject("unknown", message);
    }
}
