package com.workmark.leave.scheduler;

import com.workmark.common.exception.ApiException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.NonTransientDataAccessResourceException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.UnexpectedRollbackException;

import java.sql.SQLException;
import java.sql.SQLTransientException;

/** Maps thrown exceptions onto the bounded failure taxonomy used for retry, backoff and reporting. */
@Component
public class LeaveAccrualFailureClassifier {
    public LeaveAccrualFailureClass classify(Throwable throwable) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 8; depth++, current = current.getCause()) {
            if (current instanceof LeaveAccrualProcessingException processing) {
                return processing.failureClass();
            }
            if (current instanceof CannotAcquireLockException || current instanceof ConcurrencyFailureException
                    || current instanceof DataIntegrityViolationException) {
                return LeaveAccrualFailureClass.CONCURRENCY_CONFLICT;
            }
            if (current instanceof TransientDataAccessException || current instanceof RecoverableDataAccessException
                    || current instanceof QueryTimeoutException || current instanceof CannotCreateTransactionException
                    || current instanceof TransactionSystemException || current instanceof UnexpectedRollbackException
                    || current instanceof NonTransientDataAccessResourceException
                    || current instanceof SQLTransientException
                    || current instanceof java.net.SocketException || current instanceof java.io.IOException) {
                return LeaveAccrualFailureClass.RETRYABLE_INFRASTRUCTURE;
            }
            if (current instanceof SQLException sql) {
                return isConnectionFailure(sql.getSQLState())
                        ? LeaveAccrualFailureClass.RETRYABLE_INFRASTRUCTURE
                        : LeaveAccrualFailureClass.PERMANENT_CONFIGURATION;
            }
            if (current instanceof ApiException api) {
                return api.getStatus() == HttpStatus.CONFLICT || api.getStatus() == HttpStatus.NOT_FOUND
                        ? LeaveAccrualFailureClass.ELIGIBILITY
                        : LeaveAccrualFailureClass.PERMANENT_CONFIGURATION;
            }
            if (current instanceof IllegalArgumentException || current instanceof IllegalStateException
                    || current instanceof NullPointerException || current instanceof ArithmeticException) {
                return LeaveAccrualFailureClass.PERMANENT_CONFIGURATION;
            }
        }
        return LeaveAccrualFailureClass.RETRYABLE_INFRASTRUCTURE;
    }

    public LeaveAccrualReasonCode reasonCode(Throwable throwable, LeaveAccrualFailureClass failureClass) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 8; depth++, current = current.getCause()) {
            if (current instanceof LeaveAccrualProcessingException processing && processing.reasonCode() != null) {
                return processing.reasonCode();
            }
        }
        return switch (failureClass) {
            case CONCURRENCY_CONFLICT -> LeaveAccrualReasonCode.CONCURRENCY_CONFLICT;
            case RETRYABLE_INFRASTRUCTURE -> LeaveAccrualReasonCode.RETRYABLE_INFRASTRUCTURE;
            case ELIGIBILITY -> LeaveAccrualReasonCode.LEDGER_VALIDATION_REJECTED;
            case AMBIGUOUS_HISTORY -> LeaveAccrualReasonCode.AMBIGUOUS_EMPLOYMENT_HISTORY;
            case UNSUPPORTED_POLICY -> LeaveAccrualReasonCode.UNSUPPORTED_POLICY_CAP_WITHOUT_RULE;
            case PERMANENT_CONFIGURATION -> LeaveAccrualReasonCode.PERMANENT_CONFIGURATION;
        };
    }

    /** Operator-facing detail: exception type and sanitized message without stack frames or identifiers. */
    public String detail(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? "" : root.getMessage().replaceAll("\\s+", " ").trim();
        String text = root.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
        return text.length() > 1000 ? text.substring(0, 1000) : text;
    }

    private boolean isConnectionFailure(String sqlState) {
        return sqlState != null && (sqlState.startsWith("08") || sqlState.startsWith("53")
                || sqlState.startsWith("57") || sqlState.startsWith("58"));
    }
}
