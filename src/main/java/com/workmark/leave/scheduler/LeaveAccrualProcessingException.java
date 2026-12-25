package com.workmark.leave.scheduler;

/** Raised by the scheduler when a policy or history state must fail closed rather than be processed. */
public class LeaveAccrualProcessingException extends RuntimeException {
    private final LeaveAccrualFailureClass failureClass;
    private final LeaveAccrualReasonCode reasonCode;

    public LeaveAccrualProcessingException(LeaveAccrualFailureClass failureClass,
                                           LeaveAccrualReasonCode reasonCode, String message) {
        super(message);
        this.failureClass = failureClass;
        this.reasonCode = reasonCode;
    }

    public LeaveAccrualFailureClass failureClass() {
        return failureClass;
    }

    public LeaveAccrualReasonCode reasonCode() {
        return reasonCode;
    }
}
