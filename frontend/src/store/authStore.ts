import { create } from 'zustand';
import {
  login as loginService,
  patientLogin as patientLoginService,
  logout as logoutService,
  getMe as getMeService,
} from '../services/auth.service';
import type { User, LoginRequest, PatientLoginRequest } from '../types/auth';

interface AuthState {
  user: User | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  isLoggingOut: boolean;

  // Actions
  login: (data: LoginRequest) => Promise<void>;
  patientLogin: (data: PatientLoginRequest) => Promise<void>;
  logout: () => Promise<void>;
  fetchUser: () => Promise<void>;
  setUser: (user: User | null) => void;
  reset: () => void;
}

export const useAuthStore = create<AuthState>((set, get) => ({
  user: null,
  isAuthenticated: false,
  isLoading: true, // Start as true to check auth on app init
  isLoggingOut: false,

  login: async (data: LoginRequest) => {
    const response = await loginService(data);
    const user = response.data;
    set({
      user: {
        id: user.id,
        email: user.email,
        username: user.username,
        role: user.role,
        avatarUrl: user.avatarUrl,
        employeeId: user.employeeId ?? null,
        dentistId: user.dentistId ?? null,
        patientId: user.patientId ?? null,
        phone: user.phone || null,
        phoneNumber: user.phone || null,
      },
      isAuthenticated: true,
      isLoading: false,
    });
  },

  patientLogin: async (data: PatientLoginRequest) => {
    const response = await patientLoginService(data);
    const user = response.data;
    const phone = data.phone?.trim() || user.phone || null;
    if (phone) {
      try {
        localStorage.setItem('patient_phone', phone);
      } catch (e) {}
    }
    set({
      user: {
        id: user.id,
        email: user.email,
        username: user.username,
        role: user.role,
        avatarUrl: user.avatarUrl,
        employeeId: user.employeeId ?? null,
        dentistId: user.dentistId ?? null,
        patientId: user.patientId ?? null,
        phone: phone,
        phoneNumber: phone,
      },
      isAuthenticated: true,
      isLoading: false,
    });
  },

  logout: async () => {
    if (get().isLoggingOut) return;
    set({ isLoggingOut: true });
    try {
      await logoutService();
    } catch {
      // Even if API fails, clear local state
    } finally {
      try {
        localStorage.removeItem('patient_phone');
      } catch {
        // ignore storage errors
      }
      set({
        user: null,
        isAuthenticated: false,
        isLoading: false,
        isLoggingOut: false,
      });
    }
  },

  fetchUser: async () => {
    try {
      set({ isLoading: true });
      const response = await getMeService();
      const user = response.data;
      const phone = user.phone || (typeof localStorage !== 'undefined' ? localStorage.getItem('patient_phone') : null);
      set({
        user: {
          id: user.id,
          email: user.email,
          username: user.username,
          role: user.role,
          avatarUrl: user.avatarUrl,
          employeeId: user.employeeId ?? null,
          dentistId: user.dentistId ?? null,
          patientId: user.patientId ?? null,
          phone: phone,
          phoneNumber: phone,
        },
        isAuthenticated: true,
        isLoading: false,
      });
    } catch {
      set({
        user: null,
        isAuthenticated: false,
        isLoading: false,
      });
    }
  },

  setUser: (user: User | null) => {
    set({
      user,
      isAuthenticated: !!user,
    });
  },

  reset: () => {
    set({
      user: null,
      isAuthenticated: false,
      isLoading: false,
      isLoggingOut: false,
    });
  },
}));
