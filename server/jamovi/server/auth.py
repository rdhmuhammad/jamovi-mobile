"""Bearer JWT / OAuth & Access-Key Gateway Authentication (JM-102).

Replaces the single global ``JAMOVI_ACCESS_KEY`` cookie check with per-request
bearer token verification across HTTP REST routes and ``/{instance_id}/coms``
WebSocket upgrades, scoping every request to ``Principal.user_id`` and any
token-pinned ``instance_id`` claims.
"""

from __future__ import annotations

import argparse
import hmac
import json
import re
import time
from dataclasses import dataclass, field
from typing import Any, Callable

import jwt
from aiohttp import web

from .utils import conf

_SAFE_USER_ID_RE = re.compile(r'^[A-Za-z0-9._:@-]{1,128}$')
_INSTANCE_ID_RE = re.compile(r'^[a-fA-F0-9-]{8,64}$')
_PUBLIC_PATHS = frozenset({'/version', '/analyses/version', '/results/version'})


class AuthError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status
        self.message = message


@dataclass(frozen=True)
class Principal:
    user_id: str
    auth_mode: str
    allowed_instances: frozenset[str] | None = None
    claims: dict[str, Any] = field(default_factory=dict)

    def allows_instance(self, instance_id: str) -> bool:
        if self.allowed_instances is None:
            return True
        return instance_id in self.allowed_instances


PRINCIPAL_KEY: web.RequestKey[Principal] = web.RequestKey('principal', Principal)


class TokenAuthenticator:
    """Validates Bearer JWTs (or legacy access keys when explicitly enabled)."""

    def __init__(
        self,
        *,
        mode: str | None = None,
        jwt_secret: str | None = None,
        jwt_public_key: str | None = None,
        jwt_algorithms: tuple[str, ...] | None = None,
        jwt_issuer: str | None = None,
        jwt_audience: str | None = None,
        require_exp: bool | None = None,
        access_key: str | None = None,
    ):
        cfg_secret = jwt_secret if jwt_secret is not None else (conf.get('jwt_secret') or '')
        cfg_pub_key = jwt_public_key if jwt_public_key is not None else (conf.get('jwt_public_key') or '')
        cfg_pub_key_path = conf.get('jwt_public_key_path') or ''
        if not cfg_pub_key and cfg_pub_key_path:
            with open(cfg_pub_key_path, 'r', encoding='utf-8') as f:
                cfg_pub_key = f.read()

        resolved_mode = (mode or conf.get('auth_mode') or '').strip().lower()
        if not resolved_mode:
            resolved_mode = 'jwt' if (cfg_secret or cfg_pub_key) else 'access_key'

        if resolved_mode not in ('jwt', 'access_key', 'none'):
            raise ValueError(f'Unsupported JAMOVI_AUTH_MODE: {resolved_mode}')

        if resolved_mode == 'jwt' and not (cfg_secret or cfg_pub_key):
            raise ValueError('JAMOVI_AUTH_MODE=jwt requires JAMOVI_JWT_SECRET or JAMOVI_JWT_PUBLIC_KEY')

        self.mode = resolved_mode
        self._jwt_secret = cfg_secret
        self._jwt_public_key = cfg_pub_key

        if jwt_algorithms is not None:
            self._algorithms = jwt_algorithms
        else:
            raw_algs = conf.get('jwt_algorithms') or ''
            if raw_algs.strip():
                self._algorithms = tuple(a.strip() for a in raw_algs.split(',') if a.strip())
            elif cfg_pub_key:
                self._algorithms = ('RS256', 'ES256')
            else:
                self._algorithms = ('HS256',)

        self._issuer = jwt_issuer if jwt_issuer is not None else (conf.get('jwt_issuer') or None)
        self._audience = jwt_audience if jwt_audience is not None else (conf.get('jwt_audience') or None)

        if require_exp is not None:
            self._require_exp = require_exp
        else:
            self._require_exp = str(conf.get('jwt_require_exp', '1')).lower() not in ('0', 'false')

        self._access_key = access_key if access_key is not None else (conf.get('access_key') or '')

    @staticmethod
    def extract_bearer_token(request: web.Request) -> str | None:
        auth_header = request.headers.get('Authorization', '').strip()
        if auth_header:
            parts = auth_header.split(None, 1)
            if len(parts) == 2 and parts[0].lower() == 'bearer' and parts[1].strip():
                return parts[1].strip()
            raise AuthError(401, 'Malformed Authorization header; expected Bearer token')

        ws_proto = request.headers.get('Sec-WebSocket-Protocol', '')
        if ws_proto:
            tokens = [p.strip() for p in ws_proto.split(',') if p.strip()]
            for idx, item in enumerate(tokens):
                if item.lower() == 'bearer' and idx + 1 < len(tokens):
                    return tokens[idx + 1]
                if item.startswith('bearer.'):
                    return item[7:]

        cookie_tok = request.cookies.get('jamovi_token')
        if cookie_tok:
            return cookie_tok.strip()

        query_tok = request.rel_url.query.get('access_token')
        if query_tok:
            return query_tok.strip()

        return None

    def authenticate_request(self, request: web.Request) -> Principal:
        if self.mode == 'none':
            return Principal(user_id='default', auth_mode='none')

        if self.mode == 'access_key':
            if not self._access_key:
                return Principal(user_id='default', auth_mode='access_key')
            provided = (
                self.extract_bearer_token(request)
                or request.cookies.get('access_key')
                or request.rel_url.query.get('access_key')
            )
            if not provided:
                raise AuthError(401, 'Authentication required')
            if not hmac.compare_digest(provided, self._access_key):
                raise AuthError(401, 'Authentication failure')
            return Principal(user_id='default', auth_mode='access_key')

        # JWT / OAuth Bearer verification
        token = self.extract_bearer_token(request)
        if not token:
            raise AuthError(401, 'Bearer token required')
        return self.verify_jwt(token)

    def verify_jwt(self, token: str) -> Principal:
        key = self._jwt_public_key if self._jwt_public_key else self._jwt_secret
        required_claims = ['sub']
        if self._require_exp:
            required_claims.append('exp')

        options = {
            'require': required_claims,
            'verify_signature': True,
            'verify_exp': self._require_exp,
            'verify_nbf': True,
            'verify_iss': bool(self._issuer),
            'verify_aud': bool(self._audience),
        }

        try:
            claims = jwt.decode(
                token,
                key=key,
                algorithms=list(self._algorithms),
                issuer=self._issuer,
                audience=self._audience,
                options=options,
            )
        except jwt.ExpiredSignatureError as exc:
            raise AuthError(401, 'Token has expired') from exc
        except jwt.InvalidTokenError as exc:
            raise AuthError(401, f'Invalid bearer token: {exc}') from exc

        raw_user = claims.get('sub') or claims.get('user_id')
        if not isinstance(raw_user, str) or not _SAFE_USER_ID_RE.match(raw_user):
            raise AuthError(401, 'Invalid user subject claim')

        allowed_instances: frozenset[str] | None = None
        if 'instance_id' in claims and claims['instance_id'] is not None:
            inst_claim = claims['instance_id']
            if not isinstance(inst_claim, str) or not _INSTANCE_ID_RE.match(inst_claim):
                raise AuthError(401, 'Invalid instance_id claim')
            allowed_instances = frozenset({inst_claim})
        elif 'instances' in claims and claims['instances'] is not None:
            inst_list = claims['instances']
            if not isinstance(inst_list, list) or not all(
                isinstance(x, str) and _INSTANCE_ID_RE.match(x) for x in inst_list
            ):
                raise AuthError(401, 'Invalid instances claim')
            allowed_instances = frozenset(inst_list)

        return Principal(
            user_id=raw_user,
            auth_mode='jwt',
            allowed_instances=allowed_instances,
            claims=dict(claims),
        )


def extract_target_instance_id(request: web.Request) -> str | None:
    match_info = getattr(request, 'match_info', None)
    if match_info:
        inst_id = match_info.get('instance_id')
        if inst_id:
            return inst_id
        dl_path = match_info.get('path', '')
        if '/dl/' in dl_path:
            prefix = dl_path.split('/dl/', 1)[0].strip('/')
            if _INSTANCE_ID_RE.match(prefix):
                return prefix
    return None


def make_auth_middleware(
    authenticator: TokenAuthenticator,
    instance_authorizer: Callable[[Principal, str], None] | None = None,
):
    """aiohttp middleware enforcing 401/403 authentication & instance scoping."""

    @web.middleware
    async def auth_middleware(request: web.Request, handler):
        if request.method in ('GET', 'HEAD') and request.path in _PUBLIC_PATHS:
            return await handler(request)

        try:
            principal = request.get(PRINCIPAL_KEY)
            if not isinstance(principal, Principal):
                principal = authenticator.authenticate_request(request)
                request[PRINCIPAL_KEY] = principal

            target_instance_id = extract_target_instance_id(request)
            if target_instance_id:
                if not principal.allows_instance(target_instance_id):
                    raise AuthError(403, 'Token is not authorized for this instance')
                if instance_authorizer is not None:
                    instance_authorizer(principal, target_instance_id)
            return await handler(request)
        except AuthError as err:
            headers = {}
            if err.status == 401:
                headers['WWW-Authenticate'] = 'Bearer realm="jamovi"'
            return web.json_response(
                {'status': 'error', 'message': err.message},
                status=err.status,
                headers=headers,
            )

    return auth_middleware


def issue_jwt(
    user_id: str,
    secret: str,
    *,
    ttl_seconds: int = 86400,
    issuer: str | None = None,
    audience: str | None = None,
    instance_id: str | None = None,
    instances: list[str] | None = None,
    algorithm: str = 'HS256',
    extra_claims: dict[str, Any] | None = None,
) -> str:
    if not _SAFE_USER_ID_RE.match(user_id):
        raise ValueError(f'Unsafe user_id: {user_id!r}')
    now = int(time.time())
    payload: dict[str, Any] = {
        'sub': user_id,
        'iat': now,
        'nbf': now - 5,
        'exp': now + int(ttl_seconds),
    }
    if issuer:
        payload['iss'] = issuer
    if audience:
        payload['aud'] = audience
    if instance_id:
        payload['instance_id'] = instance_id
    if instances is not None:
        payload['instances'] = list(instances)
    if extra_claims:
        payload.update(extra_claims)
    return jwt.encode(payload, secret, algorithm=algorithm)


def _cli() -> None:
    parser = argparse.ArgumentParser(description='Mint a Jamovi Mobile Bearer JWT')
    parser.add_argument('--user', required=True, help='User subject identifier (sub)')
    parser.add_argument('--ttl', type=int, default=86400, help='Token lifetime in seconds')
    parser.add_argument('--instance-id', default=None, help='Optional pinned instance_id')
    parser.add_argument('--issuer', default=conf.get('jwt_issuer') or 'jamovi-mobile')
    parser.add_argument('--audience', default=conf.get('jwt_audience') or 'jamovi-client')
    args = parser.parse_args()

    secret = conf.get('jwt_secret') or ''
    if not secret:
        raise SystemExit('Error: set JAMOVI_JWT_SECRET in the environment before minting tokens.')
    tok = issue_jwt(
        user_id=args.user,
        secret=secret,
        ttl_seconds=args.ttl,
        issuer=args.issuer,
        audience=args.audience,
        instance_id=args.instance_id,
    )
    print(json.dumps({'user_id': args.user, 'expires_in': args.ttl, 'token': tok}))


if __name__ == '__main__':
    _cli()
