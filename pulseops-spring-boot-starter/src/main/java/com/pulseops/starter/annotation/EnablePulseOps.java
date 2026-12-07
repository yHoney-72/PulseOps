package com.pulseops.starter.annotation;

import com.pulseops.starter.config.PulseOpsAutoConfiguration;
import com.pulseops.starter.security.PulseOpsActuatorSecurityAutoConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ImportAutoConfiguration({
        PulseOpsAutoConfiguration.class,
        PulseOpsActuatorSecurityAutoConfiguration.class
})
public @interface EnablePulseOps {
}
