import axios from 'axios'

const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

export function register(data) {
    return request.post('/api/user/register', data)
}

export function login(data) {
    return request.post('/api/user/login', data)
}