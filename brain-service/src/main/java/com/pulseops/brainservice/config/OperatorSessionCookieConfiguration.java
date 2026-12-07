package com.pulseops.brainservice.config;

import org.apache.catalina.core.StandardContext;
import org.apache.tomcat.util.http.Rfc6265CookieProcessor;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OperatorSessionCookieConfiguration {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> operatorSessionCookieCustomizer() {
        return factory -> factory.addContextCustomizers(context -> {
            StandardContext tomcatContext = (StandardContext) context;
            tomcatContext.setSessionCookieName("PULSEOPS_SESSION");
            tomcatContext.setUseHttpOnly(true);

            var cookieProcessor = new Rfc6265CookieProcessor();
            cookieProcessor.setSameSiteCookies("strict");
            context.setCookieProcessor(cookieProcessor);
        });
    }
}
