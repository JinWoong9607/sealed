package com.roqhrcl.common.error;

import com.roqhrcl.common.observability.RequestTrace;
import java.sql.SQLException;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusiness(BusinessException e){
        ErrorCode errorCode = e.getErrorCode();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatusCode.valueOf(errorCode.status()),
                e.getMessage()
        );
        problem.setProperty("code", errorCode.code());
        return problem;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, SQLException.class})
    public ProblemDetail handleDatabase(Exception error) {
        String traceId = RequestTrace.normalizeOrGenerate(RequestTrace.current());
        String state = "unknown";
        String constraint = "unknown";
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                if (sql.getSQLState() != null && sql.getSQLState().matches("[0-9A-Z]{5}")) {
                    state = sql.getSQLState();
                }
                if (sql instanceof PSQLException pg && pg.getServerErrorMessage() != null) {
                    String name = pg.getServerErrorMessage().getConstraint();
                    if (name != null && name.matches("[a-z_][a-z0-9_]{0,62}")) constraint = name;
                }
                break;
            }
        }
        // Never pass a throwable: PostgreSQL DETAIL can contain the complete failed row.
        logger.error("traceId=" + traceId + " code=DATABASE_ERROR exception=" + error.getClass().getSimpleName()
                + " sqlState=" + state + " constraint=" + constraint);
        return failure(traceId, "DATABASE_ERROR");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception error) {
        String traceId = RequestTrace.normalizeOrGenerate(RequestTrace.current());
        logger.error("traceId=" + traceId + " code=INTERNAL_ERROR exception=" + error.getClass().getSimpleName());
        return failure(traceId, "INTERNAL_ERROR");
    }

    private ProblemDetail failure(String traceId, String code) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "일시적인 오류가 발생했습니다");
        problem.setProperty("code", code);
        problem.setProperty("traceId", traceId);
        return problem;
    }
}
