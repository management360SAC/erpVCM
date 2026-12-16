package com.vcm.crm.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.builders.WebSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Configuration
@EnableWebSecurity
@EnableGlobalMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig extends WebSecurityConfigurerAdapter {

    private final UserDetailsService userDetailsService;
    private final JwtFilter jwtFilter;

    @Value("${app.cors.allowed-origins}")
    private String allowedOrigins;

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @Override
    public AuthenticationManager authenticationManagerBean() throws Exception {
        return super.authenticationManagerBean();
    }

    @Override
    protected void configure(AuthenticationManagerBuilder auth) throws Exception {
        auth.userDetailsService(userDetailsService)
            .passwordEncoder(passwordEncoder());
    }

    @Override
    public void configure(WebSecurity web) {
        web.ignoring()
            .antMatchers(
                "/favicon.ico",
                "/css/**",
                "/js/**",
                "/images/**",
                "/webjars/**",
                "/error"
            );
    }

    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http
            .csrf().disable()
            .cors().and()
            .sessionManagement()
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            .and()
            .authorizeRequests()

                // públicos
                .antMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .antMatchers("/api/auth/**").permitAll()
                .antMatchers("/ping").permitAll()
                .antMatchers("/actuator/health").permitAll()
                // nps / leads públicos (formularios externos)
                .antMatchers("/api/nps/public/**").permitAll()
                .antMatchers("/api/leads/public/**").permitAll()
                // Meta webhook (público: Meta lo llama sin JWT)
                .antMatchers(HttpMethod.GET, "/api/webhooks/meta").permitAll()
                .antMatchers(HttpMethod.POST, "/api/webhooks/meta").permitAll()
                // (Se eliminaron /bcrypt/** y /api/test/** — endpoints de utilidad peligrosos
                //  que el frontend no usa.)

                // operaciones destructivas / sensibles: restringidas a ADMIN/MANAGER.
                // Los roles reales son ADMIN, MANAGER, OPERADOR, USER (db/mysql-init y los
                // hasRole existentes). Se declaran ANTES de las reglas más amplias.
                .antMatchers(HttpMethod.DELETE, "/api/clients/*").hasAnyRole("ADMIN", "MANAGER")
                .antMatchers(HttpMethod.DELETE, "/api/quotes/**").hasAnyRole("ADMIN", "MANAGER")
                .antMatchers(HttpMethod.PATCH, "/api/quotes/*/approve", "/api/quotes/*/reject")
                    .hasAnyRole("ADMIN", "MANAGER")
                .antMatchers(HttpMethod.POST, "/api/users/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.DELETE, "/api/users/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.POST, "/api/ai/email/send").hasAnyRole("ADMIN", "MANAGER")

                // roles
                .antMatchers(HttpMethod.GET, "/api/roles/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.POST, "/api/roles/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.PUT, "/api/roles/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.DELETE, "/api/roles/**").hasRole("ADMIN")

                // users
                .antMatchers(HttpMethod.GET, "/api/users/**").authenticated()
                .antMatchers(HttpMethod.PUT, "/api/users/**").hasRole("ADMIN")

                // services
                .antMatchers(HttpMethod.GET, "/api/services/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.POST, "/api/services/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.PUT, "/api/services/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.DELETE, "/api/services/**").hasRole("ADMIN")

                // client services
                .antMatchers(HttpMethod.GET, "/api/clients/*/services/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.POST, "/api/clients/*/services/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.PUT, "/api/clients/*/services/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.DELETE, "/api/clients/*/services/**").hasRole("ADMIN")

                // ops
                .antMatchers(HttpMethod.GET, "/api/ops/service-tracking/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.POST, "/api/ops/service-tracking/**").hasAnyRole("ADMIN", "USER")

                .antMatchers(HttpMethod.GET, "/api/ops/nps/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.POST, "/api/ops/nps/**").hasAnyRole("ADMIN", "USER")

                // leads
                .antMatchers(HttpMethod.GET, "/api/leads/stats").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.GET, "/api/leads/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.POST, "/api/leads/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.PUT, "/api/leads/**").hasAnyRole("ADMIN", "USER")
                .antMatchers(HttpMethod.DELETE, "/api/leads/**").hasRole("ADMIN")

                // otros módulos
                .antMatchers("/api/contracted-services/**").hasAnyRole("ADMIN", "USER")
                .antMatchers("/api/billing/**").hasAnyRole("ADMIN", "USER")
                .antMatchers("/api/alerts-reminders/**").authenticated()

                // dashboard & proyecciones
                .antMatchers(HttpMethod.GET, "/api/dashboard/**").authenticated()
                .antMatchers(HttpMethod.GET, "/api/proyecciones/**").authenticated()
                .antMatchers(HttpMethod.POST, "/api/proyecciones/**").hasAnyRole("ADMIN", "MANAGER")
                .antMatchers(HttpMethod.DELETE, "/api/proyecciones/**").hasAnyRole("ADMIN", "MANAGER")

                // integrations (Meta, etc.)
                .antMatchers("/api/integrations/**").hasAnyRole("ADMIN", "MANAGER")

                // marketing
                .antMatchers("/api/marketing/**").hasAnyRole("ADMIN", "USER", "MANAGER")

                // analytics
                .antMatchers("/api/analytics/**").hasAnyRole("ADMIN", "USER", "MANAGER", "OPERADOR")

                // importación masiva
                .antMatchers("/api/import/**").hasAnyRole("ADMIN", "MANAGER")

                // asistente IA
                .antMatchers("/api/ai/**").authenticated()

                // reportes
                .antMatchers(HttpMethod.GET, "/api/reportes/auditoria/**").hasRole("ADMIN")
                .antMatchers(HttpMethod.GET, "/api/reportes/**").hasAnyRole("ADMIN", "USER", "MANAGER", "OPERADOR")
                
                .anyRequest().authenticated()
            .and()
            .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // Orígenes desde app.cors.allowed-origins (lista separada por comas).
        // El valor por defecto en application.properties conserva los orígenes que
        // estaban hardcodeados, para no romper producción.
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
            .map(String::trim)
            .filter(o -> !o.isEmpty())
            .collect(Collectors.toList());
        config.setAllowedOrigins(origins);

        config.setAllowedMethods(Arrays.asList(
            "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"
        ));

        config.setAllowedHeaders(Arrays.asList(
            "Authorization", "Content-Type", "Accept", "Origin", "X-Requested-With"
        ));

        config.setExposedHeaders(Arrays.asList(
            "Authorization", "Content-Type"
        ));

        config.setAllowCredentials(false);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);

        return source;
    }
}