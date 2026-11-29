package com.handigital.talenthiring.authservice.dto;

/** Login success payload — identity only. The JWT is deliberately absent: it
 * ships as an HttpOnly cookie (see CookieService) so no script on the page can
 * read it. Mirrors Python's {@code LoginData}. */
public record LoginResponse(Integer userId, String username, String name, String email) {
}
