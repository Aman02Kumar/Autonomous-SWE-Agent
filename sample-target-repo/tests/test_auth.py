import time
import pytest
from src.auth.jwt import create_token, verify_token, TokenExpiredError, TokenError
from src.auth.middleware import authenticate_request

SECRET = 'test-secret-key-123'

def test_valid_token():
    payload = {'user_id': 101, 'role': 'admin'}
    token = create_token(payload, SECRET, expires_in=300)
    decoded = verify_token(token, SECRET)
    assert decoded['user_id'] == 101
    assert decoded['role'] == 'admin'

def test_valid_token_middleware():
    payload = {'user_id': 101, 'role': 'admin'}
    token = create_token(payload, SECRET, expires_in=300)
    success, msg, user = authenticate_request({'Authorization': f'Bearer {token}'}, SECRET)
    assert success is True
    assert user['user_id'] == 101

def test_tampered_signature_fails():
    token = create_token({'user_id': 101}, SECRET, expires_in=300)
    parts = token.split('.')
    tampered_token = f'{parts[0]}.{parts[1]}.bad_signature'
    with pytest.raises(TokenError):
        verify_token(tampered_token, SECRET)

def test_expired_token_rejected():
    payload = {'user_id': 102, 'role': 'guest', 'exp': int(time.time()) - 100}
    token = create_token(payload, SECRET)
    # This assertion will fail initially until fixed by SWE Agent
    with pytest.raises(TokenExpiredError):
        verify_token(token, SECRET)

def test_expired_token_middleware_rejection():
    payload = {'user_id': 102, 'role': 'guest', 'exp': int(time.time()) - 100}
    token = create_token(payload, SECRET)
    success, msg, user = authenticate_request({'Authorization': f'Bearer {token}'}, SECRET)
    assert success is False
    assert 'expired' in msg.lower()
