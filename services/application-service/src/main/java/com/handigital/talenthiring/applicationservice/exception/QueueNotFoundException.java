package com.handigital.talenthiring.applicationservice.exception;

/**
 * A work-queue key that is unknown OR not owned by the caller's role — both
 * answered with the same 404 so the endpoint never confirms which queues
 * other roles have.
 */
public class QueueNotFoundException extends RuntimeException {

    public QueueNotFoundException(String key) {
        super("No such queue: " + key);
    }
}
