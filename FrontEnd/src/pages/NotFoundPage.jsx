import React from 'react';
import { Link } from 'react-router-dom';
import { Navbar } from '../components/Navbar';
import { Footer } from '../components/Footer';
import { ArrowLeft } from 'lucide-react';

export const NotFoundPage = () => {
  return (
    <div className="d-flex flex-column min-vh-100" style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }}>
      <Navbar />
      <div className="container text-center my-auto py-5">
        <h1 className="display-1 fw-bold font-mono" style={{ color: 'var(--primary-purple)' }}>404</h1>
        <h3 className="text-white mb-3">Page Not Found</h3>
        <p className="small mb-4" style={{ color: 'var(--text-secondary)' }}>
          The page or workspace you are looking for does not exist or has been moved.
        </p>
        <Link to="/login" className="btn btn-purple-gradient px-4 d-inline-flex align-items-center gap-2">
          <ArrowLeft size={16} /> Go to Login
        </Link>
      </div>
      <Footer />
    </div>
  );
};
