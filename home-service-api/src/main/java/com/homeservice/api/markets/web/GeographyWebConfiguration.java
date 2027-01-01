package com.homeservice.api.markets.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Bounds the body of a city, sub-city or coverage zone write before it is read: a boundary is
 * parsed into lists before its positions are counted ({@code too_many_positions}), so a body is
 * refused by its declared {@code Content-Length} first (413, markets.yaml MarketSetupTooLarge). A
 * body that declares no length is refused too, as it cannot be bounded here.
 * <p>
 * The {@link WebMvcConfigurer} is a bean method, not this class, as in the payment webhooks: a
 * {@code @WebMvcTest} slice includes every {@code WebMvcConfigurer} component it scans.
 */
@Configuration(proxyBeanMethods = false)
class GeographyWebConfiguration {

	/** The largest body of a geography write: 1 MiB, ILLUSTRATIVE until load-tested (10000 positions fit). */
	static final long MAX_BODY_BYTES = 1024 * 1024;

	@Bean
	WebMvcConfigurer geographyBodyLimitConfigurer() {
		return new WebMvcConfigurer() {

			@Override
			public void addInterceptors(InterceptorRegistry registry) {
				registry.addInterceptor(new BodyLimit()).addPathPatterns("/api/v1/admin/markets/*/**");
			}

		};
	}

	/** Refuses a POST or PUT to {@link GeographyController} with a body that is too long or of no declared length. */
	static final class BodyLimit implements HandlerInterceptor {

		@Override
		public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
			if (!(handler instanceof HandlerMethod method) || method.getBeanType() != GeographyController.class) {
				return true;
			}
			if (!HttpMethod.POST.matches(request.getMethod()) && !HttpMethod.PUT.matches(request.getMethod())) {
				return true;
			}
			long length = request.getContentLengthLong();
			if (length < 0 || length > MAX_BODY_BYTES) {
				throw new GeographyBodyTooLargeException();
			}
			return true;
		}

	}

}
