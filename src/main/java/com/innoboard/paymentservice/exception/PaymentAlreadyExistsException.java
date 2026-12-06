package com.innoboard.paymentservice.exception;

public class PaymentAlreadyExistsException extends RuntimeException {

    public PaymentAlreadyExistsException(String orderId) {
        super("A PENDING or SUCCESS payment for order %s already exists".formatted(orderId));
    }
}
