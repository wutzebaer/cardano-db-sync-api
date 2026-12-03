package de.peterspace.cardanodbsyncapi.config;

import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.filter.CommonsRequestLoggingFilter;

/** Logs every request with its query, its body and how long it took. */
@WebFilter
public class RequestLoggingFilterConfig extends CommonsRequestLoggingFilter {

  /**
   * The filter is one object for all requests, so the start of a request is kept with the request.
   */
  private static final String STARTED = RequestLoggingFilterConfig.class.getName() + ".started";

  public RequestLoggingFilterConfig() {
    super();
    setAfterMessagePrefix("");
    setAfterMessageSuffix("");
    setIncludeQueryString(true);
    setIncludePayload(true);
    setMaxPayloadLength(10000);
    setIncludeHeaders(false);
    setIncludeClientInfo(false);
  }

  @Override
  protected void beforeRequest(HttpServletRequest request, String message) {
    request.setAttribute(STARTED, System.currentTimeMillis());
  }

  @Override
  protected void afterRequest(HttpServletRequest request, String message) {
    Object started = request.getAttribute(STARTED);
    String took =
        started instanceof Long start ? " took " + (System.currentTimeMillis() - start) + "ms" : "";
    super.afterRequest(request, message + took);
  }
}
