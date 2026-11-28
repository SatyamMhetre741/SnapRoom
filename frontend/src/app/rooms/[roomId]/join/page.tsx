'use client';

import React, { useState, useEffect, Suspense } from 'react';
import { useParams, useRouter } from 'next/navigation';
import Link from 'next/link';
import { ArrowLeft, Check, Loader2, AlertCircle, LogIn, UserPlus } from 'lucide-react';
import { WebcamEnroll } from '../../../../components/WebcamEnroll';
import { Header } from '../../../../components/Header';
import { AuthModal } from '../../../../components/AuthModal';
import { roomService } from '../../../../services/roomService';
import { useAuth } from '../../../../context/AuthContext';
import { Room, EnrollmentResponse } from '../../../../types';

function JoinRoomContent() {
  const params = useParams();
  const router = useRouter();
  const rawCode = (params?.roomId as string) || (params?.inviteCode as string) || '';
  const inviteCode = decodeURIComponent(rawCode).trim();
  const { user: currentUser, logout, isLoading } = useAuth();

  const [room, setRoom] = useState<Room | null>(null);

  const [isLoadingRoom, setIsLoadingRoom] = useState(Boolean(inviteCode));
  const [roomError, setRoomError] = useState<string | null>(inviteCode ? null : 'No room code provided. Please check your invite link.');
  const [enrollmentSuccess, setEnrollmentSuccess] = useState<EnrollmentResponse | null>(null);
  const [showAuthModal, setShowAuthModal] = useState(false);
  const [authMode, setAuthMode] = useState<'login' | 'register'>('login');

  useEffect(() => {
    let active = true;
    if (inviteCode) {
      roomService
        .getRoomByInviteCode(inviteCode)
        .then((found) => {
          if (active) {
            setRoom(found);
            setRoomError(null);
            setIsLoadingRoom(false);
          }
        })
        .catch((err: unknown) => {
          if (active) {
            setIsLoadingRoom(false);
            const status = (err as { status?: number })?.status;
            if (status === 404) {
              setRoomError(`No event room exists with invite code "${inviteCode}". Please verify your invite link or code with the event host.`);
            } else {
              setRoomError((err as Error).message || 'Unable to connect to this event room. Please check your network connection.');
            }
          }
        });
    }

    return () => {
      active = false;
    };
  }, [inviteCode]);

  const handleEnrolled = (result: EnrollmentResponse) => {
    setEnrollmentSuccess(result);
  };

  const handleLogout = () => {
    logout();
  };

  return (
    <div className="min-h-screen flex flex-col bg-[#0b0c0e] text-slate-100">
      <Header
        user={currentUser}
        onLogout={handleLogout}
        onOpenAuth={(mode) => {
          setAuthMode(mode || 'login');
          setShowAuthModal(true);
        }}
      />

      <main className="flex-1 flex flex-col items-center justify-center p-4 sm:p-6 lg:p-8">
        <div className="w-full max-w-md mx-auto">
          {/* Back link */}
          <Link
            href="/"
            className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white transition-colors mb-4"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            <span>Back to home</span>
          </Link>

          {/* 1. Loading State */}
          {isLoadingRoom && (
            <div className="rounded-2xl border border-white/[0.08] bg-[#14171d] p-8 text-center shadow-2xl">
              <Loader2 className="h-7 w-7 animate-spin text-[#ff4d2d] mx-auto mb-3" />
              <h3 className="text-sm font-semibold text-white">Verifying event room...</h3>
              <p className="text-xs text-slate-400 mt-1 font-mono">{inviteCode}</p>
            </div>
          )}

          {/* 2. Room Not Found / Error State: Never load webcam or allow access requests */}
          {!isLoadingRoom && roomError && (
            <div className="rounded-2xl border border-rose-500/20 bg-[#14171d] p-7 text-center shadow-2xl">
              <div className="h-12 w-12 rounded-full bg-rose-500/10 text-rose-400 flex items-center justify-center mx-auto mb-3">
                <AlertCircle className="h-6 w-6" />
              </div>
              <h2 className="text-lg font-bold text-white tracking-tight">Event Room Not Found</h2>
              <p className="text-xs text-slate-300 mt-2 leading-relaxed">
                {roomError}
              </p>
              <div className="mt-6 flex flex-col sm:flex-row gap-2.5">
                <button
                  onClick={() => router.push('/')}
                  className="flex-1 rounded-lg bg-[#ff4d2d] py-2.5 px-4 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                >
                  Return to home
                </button>
              </div>
            </div>
          )}

          {/* 3. Room Found: Authenticated vs Unauthenticated */}
          {!isLoadingRoom && !roomError && room && (
            <>
              {/* Room Banner */}
              <div className="mb-4 p-3.5 rounded-xl bg-[#14171d] border border-white/[0.08] flex items-center justify-between">
                <div>
                  <span className="text-[11px] text-slate-400">Joining event</span>
                  <h2 className="text-sm font-semibold text-white">{room.name}</h2>
                </div>
                <div className="text-xs font-mono text-slate-200 bg-[#0b0c0e] px-2.5 py-1 rounded border border-white/[0.08]">
                  {room.inviteCode}
                </div>
              </div>

              {/* If user is NOT logged in: Prompt to sign in first */}
              {!isLoading && !currentUser ? (
                <div className="rounded-2xl border border-white/[0.1] bg-[#14171d] p-7 text-center shadow-2xl">
                  <div className="h-12 w-12 rounded-full bg-[#1a1e27] border border-white/[0.1] text-slate-200 flex items-center justify-center mx-auto mb-3">
                    <LogIn className="h-5 w-5 text-[#ff4d2d]" />
                  </div>
                  <h3 className="text-lg font-bold text-white tracking-tight">Sign in to request photos</h3>
                  <p className="text-xs text-slate-400 mt-2 leading-relaxed">
                    You need an account so your facial embedding matches can be privately routed and delivered only to you.
                  </p>

                  <div className="mt-6 space-y-2.5">
                    <button
                      onClick={() => {
                        setAuthMode('login');
                        setShowAuthModal(true);
                      }}
                      className="w-full inline-flex items-center justify-center gap-2 rounded-lg bg-[#ff4d2d] py-2.5 px-4 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                    >
                      <LogIn className="h-4 w-4" />
                      <span>Sign in with email</span>
                    </button>
                    <button
                      onClick={() => {
                        setAuthMode('register');
                        setShowAuthModal(true);
                      }}
                      className="w-full inline-flex items-center justify-center gap-2 rounded-lg bg-[#1a1e27] border border-white/[0.1] py-2.5 px-4 text-xs font-medium text-slate-200 hover:bg-[#222834] transition-colors"
                    >
                      <UserPlus className="h-4 w-4" />
                      <span>Create an account</span>
                    </button>
                  </div>
                </div>
              ) : enrollmentSuccess ? (
                /* Success Confirmation */
                <div className="rounded-2xl border border-emerald-500/30 bg-[#14171d] p-8 text-center shadow-2xl">
                  <div className="h-12 w-12 rounded-full bg-emerald-500/10 text-emerald-400 flex items-center justify-center mx-auto mb-3">
                    <Check className="h-6 w-6" />
                  </div>
                  <h3 className="text-lg font-semibold text-white mb-1">
                    {enrollmentSuccess.role === 'LEADER' ? 'Selfie enrolled' : 'Access requested'}
                  </h3>
                  <p className="text-xs text-slate-400 leading-relaxed mb-5">
                    {enrollmentSuccess.role === 'LEADER'
                      ? 'Your face alignment was processed. Your match percentages are now available across your event gallery.'
                      : 'Your face alignment was processed. As soon as the host approves your request, your matched photos will appear in your gallery.'}
                  </p>
                  <button
                    onClick={() => router.push(`/rooms/${room.id}`)}
                    className="rounded-lg bg-[#ff4d2d] px-5 py-2.5 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                  >
                    Go to event workspace
                  </button>
                </div>
              ) : (
                /* Webcam Face Alignment */
                <WebcamEnroll
                  inviteCode={room.inviteCode}
                  onEnrolled={handleEnrolled}
                  onCancel={() => router.push('/')}
                />
              )}
            </>
          )}
        </div>
      </main>

      {/* Auth Modal (can open from Header or the Join card) */}
      {showAuthModal && (
        <AuthModal
          initialMode={authMode}
          onSuccess={() => {
            setShowAuthModal(false);
          }}
          onClose={() => setShowAuthModal(false)}
        />
      )}
    </div>
  );
}

export default function JoinRoomPage() {
  return (
    <Suspense
      fallback={
        <div className="min-h-screen flex items-center justify-center bg-[#0b0c0e] text-slate-300">
          <Loader2 className="h-6 w-6 animate-spin text-slate-400" />
        </div>
      }
    >
      <JoinRoomContent />
    </Suspense>
  );
}
