package com.norte.shared.infrastructure.events;

import java.lang.reflect.Method;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.TenantScoped;
import org.aopalliance.intercept.MethodInterceptor;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Eventos entre módulos (pasos 2.1 y 2.2).
 *
 * <p>{@code @ApplicationModuleListener} es asíncrono, así que el oyente corre en otro hilo, sin la petición ni su JWT.
 * Este asesor envuelve todo oyente cuyo único parámetro sea un {@link TenantScoped} y fija el tenant del evento antes de
 * que se abra su transacción: va por dentro de {@code @Async} (que se añade delante de los demás asesores) y por fuera
 * de {@code @Transactional} (orden mayor que el suyo).
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableScheduling
class EventsConfig {

	/** Por fuera de la transacción, que tiene la precedencia más baja. */
	static final int TENANT_ADVISOR_ORDER = Ordered.LOWEST_PRECEDENCE - 100;

	@Bean
	@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
	static Advisor tenantScopedListenerAdvisor() {
		MethodInterceptor interceptor = invocation -> {
			TenantScoped event = (TenantScoped) invocation.getArguments()[0];
			return TenantContext.callAs(event.tenantId(), invocation::proceed);
		};
		DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(new TenantScopedListenerPointcut(), interceptor);
		advisor.setOrder(TENANT_ADVISOR_ORDER);
		return advisor;
	}

	/** Métodos oyente (también {@code @TransactionalEventListener} y {@code @ApplicationModuleListener}). */
	static final class TenantScopedListenerPointcut extends StaticMethodMatcherPointcut {

		@Override
		public boolean matches(Method method, Class<?> targetClass) {
			Method target = AopUtils.getMostSpecificMethod(method, targetClass);
			return target.getParameterCount() == 1 && TenantScoped.class.isAssignableFrom(target.getParameterTypes()[0])
					&& AnnotatedElementUtils.hasAnnotation(target, EventListener.class);
		}

	}

}
