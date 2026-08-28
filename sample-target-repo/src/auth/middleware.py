from src.auth.jwt import verify_token, TokenExpiredError, TokenError

def authenticate_request(headers: dict, secret: str = 'super-jwt-secret') -> tuple[bool, str, dict]:
    auth_header = headers.get('Authorization', '')
    if not auth_header.startswith('Bearer '):
        return False, 'Missing or malformed Authorization header', {}
        
    token = auth_header.split(' ', 1)[1].strip()
    try:
        payload = verify_token(token, secret)
        return True, 'Authenticated', payload
    except TokenExpiredError:
        return False, 'Token expired: Please log in again', {}
    except TokenError as e:
        return False, f'Authentication failed: {str(e)}', {}
