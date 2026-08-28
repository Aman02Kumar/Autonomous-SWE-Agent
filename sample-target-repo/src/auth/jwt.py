import hmac
import hashlib
import json
import base64
import time

class TokenError(Exception):
    pass

class TokenExpiredError(TokenError):
    pass

def _base64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode('utf-8').rstrip('=')

def _base64url_decode(data: str) -> bytes:
    try:
        padding = '=' * ((4 - len(data) % 4) % 4)
        return base64.urlsafe_b64decode(data + padding)
    except Exception as e:
        raise TokenError(f'Base64 decoding failed: {str(e)}')

def create_token(payload: dict, secret: str, expires_in: int = 3600) -> str:
    header = {'alg': 'HS256', 'typ': 'JWT'}
    payload_copy = dict(payload)
    if 'exp' not in payload_copy:
        payload_copy['exp'] = int(time.time()) + expires_in
        
    h_b64 = _base64url_encode(json.dumps(header).encode('utf-8'))
    p_b64 = _base64url_encode(json.dumps(payload_copy).encode('utf-8'))
    signing_input = f'{h_b64}.{p_b64}'.encode('utf-8')
    
    signature = hmac.new(secret.encode('utf-8'), signing_input, hashlib.sha256).digest()
    s_b64 = _base64url_encode(signature)
    
    return f'{h_b64}.{p_b64}.{s_b64}'

def verify_token(token: str, secret: str) -> dict:
    parts = token.split('.')
    if len(parts) != 3:
        raise TokenError('Invalid token structure')
        
    h_b64, p_b64, s_b64 = parts
    signing_input = f'{h_b64}.{p_b64}'.encode('utf-8')
    
    expected_sig = hmac.new(secret.encode('utf-8'), signing_input, hashlib.sha256).digest()
    actual_sig = _base64url_decode(s_b64)
    
    if not hmac.compare_digest(expected_sig, actual_sig):
        raise TokenError('Invalid token signature')
        
    payload = json.loads(_base64url_decode(p_b64).decode('utf-8'))
    
    # BUG: Expired tokens are NOT validated here!
    # Missing:
    # if 'exp' in payload and time.time() > payload['exp']:
    #     raise TokenExpiredError('Token has expired')
        
    return payload
