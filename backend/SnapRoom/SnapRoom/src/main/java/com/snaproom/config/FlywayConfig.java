package com.snaproom.config;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration
public class FlywayConfig implements BeanPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(FlywayConfig.class);

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof DataSource dataSource) {
            log.info("DataSource initialized ({}). Executing Flyway migrations...", beanName);
            try {
                Flyway flyway = Flyway.configure()
                        .dataSource(dataSource)
                        .locations("classpath:db/migration")
                        .baselineOnMigrate(true)
                        .baselineVersion("1")
                        .load();
                flyway.migrate();
                log.info("Flyway migrations executed successfully.");
            } catch (Exception e) {
                log.warn("Flyway migration encountered an issue (will rely on Hibernate ddl-auto): {}", e.getMessage());
            }
        }
        return bean;
    }
}
