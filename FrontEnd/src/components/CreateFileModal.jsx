import React, { useState, useEffect } from 'react';
import { FilePlus, Code2, FileText } from 'lucide-react';
import { getBoilerplate, detectLanguageFromFilename } from '../utils/boilerplate';

export const CreateFileModal = ({ show, onClose, onSubmit, loading, targetFolder = '/' }) => {
  const [fileName, setFileName] = useState('');
  const [language, setLanguage] = useState('javascript');
  const [templateOption, setTemplateOption] = useState('starter'); // 'starter' or 'empty'
  const [previewBoilerplate, setPreviewBoilerplate] = useState('');

  useEffect(() => {
    if (show) {
      setFileName('');
      setLanguage('javascript');
      setTemplateOption('starter');
      setPreviewBoilerplate('');
    }
  }, [show]);

  if (!show) return null;

  const updatePreview = (name, lang, tplOpt) => {
    if (tplOpt === 'empty') {
      setPreviewBoilerplate('// (Empty file will be created)');
      return;
    }
    const detected = detectLanguageFromFilename(name);
    const activeLang = detected !== 'plaintext' ? detected : lang;
    const bp = getBoilerplate(name, activeLang);
    setPreviewBoilerplate(bp || '// (No starter template for this type)');
  };

  const handleFileNameChange = (name) => {
    setFileName(name);
    const detected = detectLanguageFromFilename(name);
    if (detected !== 'plaintext') {
      setLanguage(detected);
    }
    updatePreview(name, detected !== 'plaintext' ? detected : language, templateOption);
  };

  const handleLanguageChange = (lang) => {
    setLanguage(lang);
    const extMap = {
      java: 'java',
      python: 'py',
      cpp: 'cpp',
      c: 'c',
      csharp: 'cs',
      go: 'go',
      rust: 'rs',
      php: 'php',
      ruby: 'rb',
      javascript: 'js',
      typescript: 'ts',
      jsx: 'jsx',
      tsx: 'tsx',
      html: 'html',
      css: 'css',
      scss: 'scss',
      json: 'json',
      xml: 'xml',
      yaml: 'yaml',
      toml: 'toml',
      sql: 'sql',
      markdown: 'md',
      plaintext: 'txt'
    };

    let newName = fileName;
    if (fileName.trim()) {
      const base = fileName.includes('.') ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
      const targetExt = extMap[lang] || 'txt';
      newName = `${base || 'file'}.${targetExt}`;
      setFileName(newName);
    }
    updatePreview(newName, lang, templateOption);
  };

  const handleTemplateOptionChange = (option) => {
    setTemplateOption(option);
    updatePreview(fileName, language, option);
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    const cleanName = fileName.trim();
    if (cleanName) {
      const finalBoilerplate = templateOption === 'empty' ? '' : getBoilerplate(cleanName, language);
      onSubmit(cleanName, language, targetFolder, finalBoilerplate);
      setFileName('');
      setTemplateOption('starter');
    }
  };

  return (
    <div
      className="modal show d-block"
      tabIndex="-1"
      style={{ backgroundColor: 'rgba(11, 7, 20, 0.85)', backdropFilter: 'blur(8px)', zIndex: 1050 }}
    >
      <div className="modal-dialog modal-dialog-centered modal-lg">
        <div className="modal-content card-dark text-light" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--border-color)' }}>
          <form onSubmit={handleSubmit}>
            <div className="modal-header border-bottom" style={{ borderColor: 'var(--border-color)' }}>
              <h5 className="modal-title d-flex align-items-center gap-2">
                <FilePlus size={20} style={{ color: 'var(--accent-purple)' }} />
                New File
              </h5>
              <button type="button" className="btn-close btn-close-white" onClick={onClose}></button>
            </div>
            <div className="modal-body py-3">
              <div className="row g-3">
                <div className="col-12 col-md-6">
                  {/* Location */}
                  <div className="mb-3">
                    <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                      Location
                    </label>
                    <div
                      className="form-control form-control-purple font-mono small py-1"
                      style={{ opacity: 0.85 }}
                    >
                      {targetFolder || '/'}
                    </div>
                  </div>

                  {/* Language / File Type */}
                  <div className="mb-3">
                    <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                      Language / File Type
                    </label>
                    <select
                      className="form-select form-control-purple shadow-none"
                      value={language}
                      onChange={(e) => handleLanguageChange(e.target.value)}
                    >
                      <optgroup label="Web & Frontend">
                        <option value="javascript">JavaScript (.js)</option>
                        <option value="jsx">React JSX (.jsx)</option>
                        <option value="typescript">TypeScript (.ts)</option>
                        <option value="tsx">React TSX (.tsx)</option>
                        <option value="html">HTML5 (.html)</option>
                        <option value="css">CSS3 (.css)</option>
                        <option value="scss">SCSS (.scss)</option>
                      </optgroup>
                      <optgroup label="General Programming">
                        <option value="python">Python 3 (.py)</option>
                        <option value="java">Java (.java)</option>
                        <option value="cpp">C++ (.cpp)</option>
                        <option value="c">C (.c)</option>
                        <option value="csharp">C# (.cs)</option>
                        <option value="go">Go (.go)</option>
                        <option value="rust">Rust (.rs)</option>
                        <option value="php">PHP (.php)</option>
                        <option value="ruby">Ruby (.rb)</option>
                      </optgroup>
                      <optgroup label="Data & Configuration">
                        <option value="json">JSON (.json)</option>
                        <option value="xml">XML (.xml)</option>
                        <option value="yaml">YAML (.yaml, .yml)</option>
                        <option value="toml">TOML (.toml)</option>
                        <option value="sql">SQL (.sql)</option>
                      </optgroup>
                      <optgroup label="Documentation & Other">
                        <option value="markdown">Markdown (.md)</option>
                        <option value="plaintext">Plain Text / Other (.txt)</option>
                      </optgroup>
                    </select>
                  </div>

                  {/* File Name */}
                  <div className="mb-3">
                    <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                      File Name *
                    </label>
                    <input
                      type="text"
                      required
                      maxLength={150}
                      className="form-control form-control-purple font-mono shadow-none"
                      placeholder="e.g. index.js, App.jsx, main.py, styles.css"
                      value={fileName}
                      onChange={(e) => handleFileNameChange(e.target.value)}
                      autoFocus
                    />
                    <span className="small" style={{ color: 'var(--text-muted)', fontSize: '0.75rem' }}>
                      Allowed: letters, numbers, dot, dash, underscore.
                    </span>
                  </div>

                  {/* Template Selection: Starter vs Empty */}
                  <div className="mb-3">
                    <label className="form-label small fw-medium mb-2 d-block" style={{ color: 'var(--text-secondary)' }}>
                      Template Option
                    </label>
                    <div className="d-flex align-items-center gap-4">
                      <div className="form-check">
                        <input
                          className="form-check-input"
                          type="radio"
                          name="templateOption"
                          id="tplStarter"
                          checked={templateOption === 'starter'}
                          onChange={() => handleTemplateOptionChange('starter')}
                        />
                        <label className="form-check-label small" htmlFor="tplStarter" style={{ color: 'var(--text-primary)', cursor: 'pointer' }}>
                          <Code2 size={13} className="me-1" style={{ color: 'var(--accent-purple)' }} />
                          Starter template
                        </label>
                      </div>
                      <div className="form-check">
                        <input
                          className="form-check-input"
                          type="radio"
                          name="templateOption"
                          id="tplEmpty"
                          checked={templateOption === 'empty'}
                          onChange={() => handleTemplateOptionChange('empty')}
                        />
                        <label className="form-check-label small" htmlFor="tplEmpty" style={{ color: 'var(--text-primary)', cursor: 'pointer' }}>
                          <FileText size={13} className="me-1" style={{ color: 'var(--text-muted)' }} />
                          Empty file
                        </label>
                      </div>
                    </div>
                  </div>
                </div>

                {/* Preview Column */}
                <div className="col-12 col-md-6">
                  <label className="form-label small fw-medium mb-1 d-flex align-items-center gap-1" style={{ color: 'var(--text-secondary)' }}>
                    <Code2 size={14} style={{ color: 'var(--accent-purple)' }} />
                    Template Preview
                  </label>
                  <pre
                    className="p-2 rounded font-mono small mb-0"
                    style={{
                      backgroundColor: 'var(--bg-input)',
                      border: '1px solid var(--border-color)',
                      color: 'var(--text-primary)',
                      height: '240px',
                      overflow: 'auto',
                      fontSize: '0.75rem',
                      lineHeight: '1.4'
                    }}
                  >
                    {previewBoilerplate || '// (Type filename or select template above)'}
                  </pre>
                </div>
              </div>
            </div>
            <div className="modal-footer border-top" style={{ borderColor: 'var(--border-color)' }}>
              <button type="button" className="btn btn-outline-purple btn-sm" onClick={onClose}>
                Cancel
              </button>
              <button
                type="submit"
                className="btn btn-purple-gradient btn-sm px-4 d-flex align-items-center gap-1"
                disabled={loading || !fileName.trim()}
              >
                {loading && <span className="spinner-border spinner-border-sm" role="status" />}
                Create File
              </button>
            </div>
          </form>
        </div>
      </div>
    </div>
  );
};
