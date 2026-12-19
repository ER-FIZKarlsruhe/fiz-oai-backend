package de.fiz.oai.backend;

import de.fiz.oai.backend.exceptions.TransformationLimitException;
import de.fiz.oai.backend.exceptions.UnknownFormatException;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.glassfish.jersey.server.spi.ResponseErrorMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.fiz.oai.backend.exceptions.AlreadyExistsException;
import de.fiz.oai.backend.exceptions.NotFoundException;

@Provider
public class FizOaiExceptionMapper implements ExceptionMapper<Throwable>, ResponseErrorMapper {

    private final Logger LOGGER = LoggerFactory.getLogger(FizOaiExceptionMapper.class);

    static final String INTERNAL_ERROR_MESSAGE = "Internal server error (reference ";

    @Context
    HttpServletRequest request;

    @Override
    public Response toResponse(Throwable t) {
        // Checked first: readers (multipart, JSON) wrap the exception in their own types
        int tooLarge = ExceptionUtils.indexOfType(t, RequestSizeLimitFilter.RequestEntityTooLargeException.class);
        if (tooLarge >= 0) {
            RequestSizeLimitFilter.RequestEntityTooLargeException e =
                (RequestSizeLimitFilter.RequestEntityTooLargeException) ExceptionUtils.getThrowableList(t).get(tooLarge);
            LOGGER.warn("URL: {}, Method: {}, Message: {}", request != null ? getOriginalURL(request) : "unknown",
                request != null ? request.getMethod() : "unknown", e.getMessage());
            return RequestSizeLimitFilter.tooLarge(e.getMaxBodyBytes());
        }
        if (t instanceof WebApplicationException) {
            LOGGER.error(buildErrorMessage(request, t), t);
            return ((WebApplicationException) t).getResponse();
        }
        // The backend's own exceptions carry a message written for the caller
        if (t instanceof NotFoundException) {
            LOGGER.error(buildErrorMessage(request, t), t);
            return Response.status(404).entity(String.valueOf(t.getMessage())).type("text/plain").build();
        }
        if (t instanceof AlreadyExistsException) {
            LOGGER.error(buildErrorMessage(request, t), t);
            return Response.status(409).entity(String.valueOf(t.getMessage())).type("text/plain").build();
        }
        if (t instanceof UnknownFormatException || t instanceof TransformationLimitException) {
            LOGGER.error(buildErrorMessage(request, t), t);
            return Response.serverError().entity(String.valueOf(t.getMessage())).type("text/plain").build();
        }
        // Anything else may carry driver messages, host names or other internals: the caller gets
        // a reference only, and the details are in the log under that reference.
        String reference = UUID.randomUUID().toString();
        LOGGER.error("Reference: " + reference + ", " + buildErrorMessage(request, t), t);
        return Response.serverError().entity(INTERNAL_ERROR_MESSAGE + reference + ")").type("text/plain").build();
    }

    private String buildErrorMessage(HttpServletRequest req, Throwable t) {
        StringBuilder message = new StringBuilder();
        message.append("URL: ").append(req != null ? getOriginalURL(req) : "unknown");
        message.append(", Method: ").append(req != null ? req.getMethod() : "unknown");
        message.append(", Message: ").append(ExceptionUtils.getRootCauseMessage(t));
        return message.toString();
    }

    private String getOriginalURL(HttpServletRequest req) {
        String scheme = req.getScheme();
        String serverName = req.getServerName();
        int serverPort = req.getServerPort();
        String contextPath = req.getContextPath();
        String servletPath = req.getServletPath();
        String pathInfo = req.getPathInfo();
        String queryString = req.getQueryString();

        StringBuilder url = new StringBuilder();
        url.append(scheme).append("://").append(serverName);

        if (serverPort != 80 && serverPort != 443) {
            url.append(":").append(serverPort);
        }

        url.append(contextPath).append(servletPath);

        if (pathInfo != null) {
            url.append(pathInfo);
        }

        if (queryString != null) {
            url.append("?").append(queryString);
        }

        return url.toString();
    }
    
}
