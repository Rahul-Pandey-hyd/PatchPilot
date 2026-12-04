package com.patchpilot.web;

import com.patchpilot.PilotException;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice
public class ConsoleAdvice {

    private static final Logger LOG = LoggerFactory.getLogger(ConsoleAdvice.class);

    @ExceptionHandler(PilotException.class)
    ModelAndView domain(final PilotException exception, final HttpServletResponse response) {
        response.setStatus(exception.status());
        return error(exception.getMessage());
    }

    @ExceptionHandler({BindException.class, MethodArgumentTypeMismatchException.class})
    ModelAndView validation(final Exception exception, final HttpServletResponse response) {
        response.setStatus(400);
        return error("Invalid submission. Select the required items and explicitly approve write operations.");
    }

    @ExceptionHandler(Exception.class)
    ModelAndView unexpected(final Exception exception, final HttpServletResponse response) {
        LOG.error("Request failed ({}) at {}", exception.getClass().getSimpleName(),
                java.util.Arrays.stream(exception.getStackTrace())
                        .filter(frame -> frame.getClassName().startsWith("com.patchpilot")).limit(5).toList());
        response.setStatus(500);
        return error("The operation failed. Review server diagnostics; do not blindly retry external writes.");
    }

    private ModelAndView error(final String message) {
        return new ModelAndView("failure", "message", message);
    }
}
