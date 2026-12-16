package com.vcm.crm.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Component
public class JwtUtil {

  private final SecretKey key;

  // TTL por defecto (ajústalos si quieres)
  private static final long ACCESS_TTL_MS  = 60 * 60 * 1000L;          // 60 minutos
  private static final long REFRESH_TTL_MS = 7 * 24 * 60 * 60 * 1000L;  // 7 días

  public JwtUtil(@Value("${app.jwt.secret}") String secret) {
    if (secret == null || secret.trim().isEmpty()) {
      throw new IllegalStateException(
          "Falta el secreto JWT: define la variable de entorno JWT_SECRET (app.jwt.secret) con al menos 32 bytes.");
    }
    byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < 32) {
      throw new IllegalStateException(
          "El secreto JWT (JWT_SECRET) es demasiado corto: mide " + bytes.length
          + " bytes y se requieren al menos 32 (256 bits) para HS256.");
    }
    this.key = Keys.hmacShaKeyFor(bytes);
  }

  /** Genera un token con subject=username, ttl en milisegundos y un claim "type"
   *  ("access" | "refresh") para que no puedan usarse indistintamente. */
  public String generateToken(String username, long ttlMillis, String type) {
    long now = System.currentTimeMillis();
    return Jwts.builder()
        .setSubject(username)
        .claim("type", type)
        .setIssuedAt(new Date(now))
        .setExpiration(new Date(now + ttlMillis))
        .signWith(key, SignatureAlgorithm.HS256)
        .compact();
  }

  /** Atajos usados por AuthController */
  public String generateAccessToken(String username) {
    return generateToken(username, ACCESS_TTL_MS, "access");
  }

  /** Access token con el rol del usuario como claim informativo (la autorización real
   *  sigue evaluándose en el backend contra la BD; el claim solo lo usa el frontend
   *  para mostrar/ocultar opciones). */
  public String generateAccessToken(String username, String role) {
    long now = System.currentTimeMillis();
    return Jwts.builder()
        .setSubject(username)
        .claim("type", "access")
        .claim("role", role == null ? "" : role)
        .setIssuedAt(new Date(now))
        .setExpiration(new Date(now + ACCESS_TTL_MS))
        .signWith(key, SignatureAlgorithm.HS256)
        .compact();
  }
  public String generateRefreshToken(String username) {
    return generateToken(username, REFRESH_TTL_MS, "refresh");
  }

  /** Tipo del token ("access"/"refresh"), o null si no se puede leer (token viejo sin claim, inválido, etc.) */
  public String getType(String token) {
    try {
      return parse(token).getBody().get("type", String.class);
    } catch (JwtException | IllegalArgumentException e) {
      return null;
    }
  }

  /** Parsea y valida firma; lanza excepción si es inválido/expirado */
  public Jws<Claims> parse(String token) {
    return Jwts.parserBuilder()
        .setSigningKey(key)
        .build()
        .parseClaimsJws(token);
  }

  /** Devuelve el subject (username) o null si algo falla */
  public String getSubject(String token) {
    try {
      return parse(token).getBody().getSubject();
    } catch (JwtException | IllegalArgumentException e) {
      return null;
    }
  }

  /** Verifica usuario y expiración contra UserDetails */
  public boolean isValid(String token, UserDetails user) {
    try {
      Claims c = parse(token).getBody();
      String sub = c.getSubject();
      Date exp = c.getExpiration();
      return sub != null
          && user != null
          && sub.equals(user.getUsername())
          && exp != null
          && exp.after(new Date());
    } catch (JwtException | IllegalArgumentException e) {
      return false;
    }
  }
}
